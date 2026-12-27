package local.lgtm.backend.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import local.lgtm.backend.execution.ExecutionResponse.Status;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Publishing rules, checked against a stand-in for the Kubo RPC API. */
class IpfsPublishingTest {

    private static final String CID = "bafybeib7vmngcevsfm5u6b5co6kvkqtg7d4u2adxdblzcvn2kzllvoxjom";

    private HttpServer kubo;
    private final List<String> queries = new ArrayList<>();
    private final List<String> bodies = new ArrayList<>();
    private volatile int status = 200;
    private volatile String answer = """
            {"Name":"main.rs","Hash":"bafkreiemok43y5l4enebbalag4amx4qjlwy7radukcq7borrllmwpbm2za","Size":"12"}
            {"Name":"output.txt","Hash":"bafkreicysg23kiwv34eg2d7qweipxwosdo2py4ldv42nbauguluen5v6am","Size":"6"}
            {"Name":"","Hash":"%s","Size":"127"}
            """.formatted(CID);

    private ExecutionService service;

    private static String tool(String envName, String fallback) {
        String v = System.getenv(envName);
        return v == null || v.isBlank() ? fallback : v;
    }

    @BeforeEach
    void start() throws IOException {
        kubo = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        kubo.createContext("/api/v0/add", exchange -> {
            queries.add(exchange.getRequestURI().getQuery());
            bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] out = answer.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, out.length);
            exchange.getResponseBody().write(out);
            exchange.close();
        });
        kubo.start();

        Limits limits = new Limits(65536, 131072, 2, 20, 2, 10 * 1024 * 1024, 10 * 1024);
        service = new ExecutionService(
                new RustCompiler(tool("LGTM_RUSTC_BIN", "rustc"), limits),
                new WasmRunner(tool("LGTM_WASMTIME_BIN", "wasmtime"), limits),
                new ExecutionMetrics(),
                new IpfsClient("http://127.0.0.1:" + kubo.getAddress().getPort(), "http://ipfs.lgtm.local/", 2),
                limits);
    }

    @AfterEach
    void stop() {
        kubo.stop(0);
    }

    @Test
    void successfulRunIsPublishedAsADirectoryOfSourceAndOutput() {
        String source = "fn main() { println!(\"shared\"); }";
        ExecutionResponse r = service.execute("rust", source);

        assertEquals(Status.SUCCESS, r.status());
        assertNotNull(r.ipfs());
        assertEquals(CID, r.ipfs().cid());
        assertEquals("http://ipfs.lgtm.local/ipfs/" + CID, r.ipfs().url());
        assertNull(r.warning());
        assertNotNull(r.timings().ipfsMs());

        assertEquals(1, bodies.size());
        assertTrue(queries.get(0).contains("wrap-with-directory=true"), queries.get(0));
        assertTrue(queries.get(0).contains("cid-version=1"), queries.get(0));
        assertTrue(queries.get(0).contains("pin=true"), queries.get(0));
        String body = bodies.get(0);
        assertTrue(body.contains("filename=\"main.rs\""), body);
        assertTrue(body.contains("filename=\"output.txt\""), body);
        assertTrue(body.contains(source), body);
        assertTrue(body.contains("shared\n"), body);
    }

    @Test
    void nothingBeyondTheTwoFilesIsSent() {
        service.execute("rust", "fn main() { println!(\"x\"); }");
        String body = bodies.get(0);
        assertEquals(2, body.split("Content-Disposition", -1).length - 1, "exactly two parts");
        assertFalse(body.contains("lgtm-run-"), "no work directory path");
        assertFalse(body.contains(System.getProperty("user.name")), "no host user name");
        assertFalse(body.contains("sha256:"), "no extra metadata");
    }

    @Test
    void failedRunsAreNeverPublished() {
        service.execute("rust", "fn main() { not rust }");
        service.execute("rust", "fn main() { panic!(\"x\"); }");
        service.execute("rust", "fn main() { loop {} }");
        service.execute("rust", "fn main() { loop { println!(\"spam\"); } }");
        service.execute("rust", "fn main() { println!(\"{}\", include_str!(\"/etc/passwd\")); }");
        assertEquals(0, bodies.size());
    }

    @Test
    void uploadFailureKeepsTheRunSuccessfulWithAWarning() {
        status = 500;
        ExecutionResponse r = service.execute("rust", "fn main() { println!(\"still fine\"); }");
        assertEquals(Status.SUCCESS, r.status());
        assertEquals("still fine\n", r.stdout());
        assertNull(r.ipfs());
        assertNotNull(r.warning());
    }

    @Test
    void anUnexpectedAnswerIsNotTurnedIntoALink() {
        answer = "{\"Name\":\"\",\"Hash\":\"x/../../evil?<script>\",\"Size\":\"1\"}\n";
        ExecutionResponse r = service.execute("rust", "fn main() { println!(\"ok\"); }");
        assertEquals(Status.SUCCESS, r.status());
        assertNull(r.ipfs());
        assertNotNull(r.warning());
    }
}
