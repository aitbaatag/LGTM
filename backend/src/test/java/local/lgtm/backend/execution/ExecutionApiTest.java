package local.lgtm.backend.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;

/** HTTP-level checks: what is refused before any code is compiled. */
// Port 9 has no listener: these tests must not publish anything to a real IPFS node.
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = "lgtm.ipfs.api-url=http://127.0.0.1:9")
class ExecutionApiTest {

    @Value("${local.server.port}")
    int port;

    private final HttpClient http = HttpClient.newHttpClient();

    private HttpResponse<String> post(String json) throws Exception {
        return http.send(request().POST(BodyPublishers.ofString(json)).build(), BodyHandlers.ofString());
    }

    private HttpRequest.Builder request() {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/executions"))
                .header("Content-Type", "application/json");
    }

    private static String body(String source) {
        return "{\"language\":\"rust\",\"source\":\"" + source.replace("\\", "\\\\").replace("\"", "\\\"") + "\"}";
    }

    @Test
    void runsCodeOverHttp() throws Exception {
        HttpResponse<String> r = post(body("fn main() { println!(\"over http\"); }"));
        assertEquals(200, r.statusCode());
        assertTrue(r.body().contains("\"status\":\"SUCCESS\""), r.body());
        assertTrue(r.body().contains("over http"), r.body());
    }

    @Test
    void rejectsUnknownLanguageAndEmptySource() throws Exception {
        assertEquals(400, post("{\"language\":\"unknown\",\"source\":\"print(1)\"}").statusCode());
        assertEquals(400, post("{\"language\":\"rust\",\"source\":\"   \"}").statusCode());
        assertEquals(400, post("{\"language\":\"rust\"}").statusCode());
        assertEquals(400, post("not json").statusCode());
    }

    @Test
    void rejectsSourceOverTheSourceLimit() throws Exception {
        // 70 kB: under the 128 kB request cap, over the 64 kB source cap.
        assertEquals(413, post(body("//" + "a".repeat(70_000))).statusCode());
    }

    @Test
    void rejectsOversizedBodyBeforeParsingIt() throws Exception {
        HttpResponse<String> r = post(body("//" + "a".repeat(1_000_000)));
        assertEquals(413, r.statusCode());
        assertTrue(r.body().contains("request body is larger"), r.body());
    }

    @Test
    void rejectsBodiesOfUnknownLength() throws Exception {
        byte[] bytes = body("fn main() {}").getBytes();
        HttpResponse<String> r = http.send(
                request().POST(BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(bytes))).build(),
                BodyHandlers.ofString());
        assertEquals(411, r.statusCode());
    }

    @Test
    void refusesExtraRequestsWhenAllSlotsAreBusy() throws Exception {
        List<Future<Integer>> calls = new ArrayList<>();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 20; i++) {
                String json = body("fn main() { println!(\"burst " + i + "\"); }");
                Callable<Integer> call = () -> post(json).statusCode();
                calls.add(pool.submit(call));
            }
        }
        int ok = 0;
        int busy = 0;
        for (Future<Integer> f : calls) {
            int status = f.get();
            if (status == 200) {
                ok++;
            } else if (status == 429) {
                busy++;
            }
        }
        assertEquals(20, ok + busy, "only 200 and 429 are expected");
        assertTrue(ok >= 1, "at least one request should run");
        assertTrue(busy >= 1, "with 2 slots, a burst of 20 should see refusals");

        // The server is still healthy afterwards.
        assertEquals(200, post(body("fn main() { println!(\"after burst\"); }")).statusCode());
    }
}
