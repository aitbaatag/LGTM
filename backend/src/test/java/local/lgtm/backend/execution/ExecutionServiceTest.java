package local.lgtm.backend.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import local.lgtm.backend.execution.ExecutionResponse.Status;
import org.junit.jupiter.api.Test;

/**
 * Defensive tests for the sandbox. They use the real rustc and wasmtime.
 * Set LGTM_RUSTC_BIN if rustc is not on the PATH.
 */
class ExecutionServiceTest {

    private static String tool(String envName, String fallback) {
        String v = System.getenv(envName);
        return v == null || v.isBlank() ? fallback : v;
    }

    // 2 s run limit keeps the timeout test quick. Memory 10 MB, output 10 kB as in production.
    private final Limits limits = new Limits(65536, 131072, 2, 20, 2, 10 * 1024 * 1024, 10 * 1024);
    private final ExecutionService service = new ExecutionService(
            new RustCompiler(tool("LGTM_RUSTC_BIN", "rustc"), limits),
            new WasmRunner(tool("LGTM_WASMTIME_BIN", "wasmtime"), limits),
            new ExecutionMetrics(),
            // Nothing listens on port 9: publishing fails fast, which these tests do not care about.
            new IpfsClient("http://127.0.0.1:9", "http://gateway.test", 2),
            limits);

    // ---------- normal behaviour ----------

    @Test
    void compilesAndRunsValidCode() {
        ExecutionResponse r = service.execute("rust", "fn main() { println!(\"{}\", 6 * 7); }");
        assertEquals(Status.SUCCESS, r.status());
        assertEquals("42\n", r.stdout());
        assertTrue(r.codeHash().startsWith("sha256:"));
        assertNotNull(r.timings().compileMs());
        assertNotNull(r.timings().executeMs());
    }

    @Test
    void reportsCompileErrorsWithoutHostPaths() {
        ExecutionResponse r = service.execute("rust", "fn main() { let x: i32 = \"a\"; }");
        assertEquals(Status.COMPILE_ERROR, r.status());
        assertTrue(r.stderr().contains("mismatched types"), r.stderr());
        assertTrue(r.stderr().contains("main.rs:1"), r.stderr());
        assertFalse(r.stderr().contains("lgtm-run-"), r.stderr());
        assertNull(r.timings().executeMs());
    }

    @Test
    void reportsPanicsAsRuntimeErrorsWithoutRuntimeNoise() {
        ExecutionResponse r = service.execute("rust", "fn main() { println!(\"before\"); panic!(\"boom\"); }");
        assertEquals(Status.RUNTIME_ERROR, r.status());
        assertEquals("before\n", r.stdout());
        assertTrue(r.stderr().contains("boom"), r.stderr());
        assertFalse(r.stderr().contains("failed to run main module"), r.stderr());
        assertFalse(r.stderr().contains("lgtm-run-"), r.stderr());
    }

    // ---------- time ----------

    @Test
    void stopsInfiniteLoopsAndLeavesNoProcessBehind() {
        ExecutionResponse r = service.execute("rust", "fn main() { loop {} }");
        assertEquals(Status.TIMEOUT, r.status());
        assertTrue(r.timings().executeMs() < 4000, "took " + r.timings().executeMs());
        assertEquals(0, ProcessHandle.current().descendants().filter(ProcessHandle::isAlive).count(),
                "a child process is still running");
    }

    // ---------- memory ----------

    @Test
    void stopsOneLargeAllocation() {
        ExecutionResponse r = service.execute("rust",
                "fn main() { let v = vec![1u8; 100 * 1024 * 1024]; println!(\"{}\", v.len()); }");
        assertEquals(Status.MEMORY_LIMIT, r.status());
        assertEquals("", r.stdout());
    }

    @Test
    void stopsGradualMemoryGrowth() {
        ExecutionResponse r = service.execute("rust",
                "fn main() { let mut v: Vec<Vec<u8>> = Vec::new(); loop { v.push(vec![7u8; 1024 * 1024]); } }");
        assertEquals(Status.MEMORY_LIMIT, r.status());
    }

    @Test
    void stopsRunawayRecursion() {
        ExecutionResponse r = service.execute("rust",
                "fn f(n: u64) -> u64 { if n == 0 { 0 } else { 1 + f(n - 1) + std::hint::black_box(n) } }"
                        + " fn main() { println!(\"{}\", f(100_000_000)); }");
        assertEquals(Status.RUNTIME_ERROR, r.status());
    }

    // ---------- output ----------

    @Test
    void acceptsExactlyTenKiBOfCombinedOutput() {
        ExecutionResponse r = service.execute("rust", """
                fn main() {
                    print!("{}", "a".repeat(6144));
                    eprint!("{}", "b".repeat(4096));
                }
                """);
        assertEquals(Status.SUCCESS, r.status());
        assertFalse(r.truncated());
        assertEquals("a".repeat(6144), r.stdout());
        assertEquals("b".repeat(4096), r.stderr());
    }

    @Test
    void rejectsOneExtraByteAcrossBothStreams() {
        ExecutionResponse r = service.execute("rust", """
                fn main() {
                    print!("{}", "a".repeat(6144));
                    eprint!("{}", "b".repeat(4097));
                }
                """);
        assertEquals(Status.OUTPUT_LIMIT, r.status());
        assertTrue(r.truncated());
        assertNull(r.timings().ipfsMs());
    }

    @Test
    void killsProgramsThatPrintTooMuch() {
        long start = System.nanoTime();
        ExecutionResponse r = service.execute("rust", "fn main() { loop { println!(\"0123456789\"); } }");
        long totalMs = (System.nanoTime() - start) / 1_000_000;
        assertEquals(Status.OUTPUT_LIMIT, r.status());
        assertTrue(r.truncated());
        assertTrue(r.stdout().length() <= 10 * 1024, "kept " + r.stdout().length());
        // Killed at the cap, not left running until the 2 s time limit.
        assertTrue(r.timings().executeMs() < 1500, "ran for " + r.timings().executeMs() + " of " + totalMs);
    }

    @Test
    void capsStderrToo() {
        ExecutionResponse r = service.execute("rust", "fn main() { loop { eprintln!(\"0123456789\"); } }");
        assertEquals(Status.OUTPUT_LIMIT, r.status());
    }

    // ---------- filesystem, network, environment ----------

    @Test
    void guestCannotReadOrWriteHostFiles() {
        ExecutionResponse r = service.execute("rust", """
                fn main() {
                    println!("read:{}", std::fs::read_to_string("/etc/passwd").is_ok());
                    println!("write:{}", std::fs::write("escape.txt", "x").is_ok());
                    println!("list:{}", std::fs::read_dir(".").is_ok());
                }
                """);
        assertEquals(Status.SUCCESS, r.status());
        assertEquals("read:false\nwrite:false\nlist:false\n", r.stdout());
    }

    @Test
    void guestCannotOpenNetworkConnections() {
        ExecutionResponse r = service.execute("rust", """
                use std::net::{TcpListener, TcpStream, UdpSocket};
                fn main() {
                    println!("tcp:{}", TcpStream::connect("1.1.1.1:80").is_ok());
                    println!("listen:{}", TcpListener::bind("0.0.0.0:9000").is_ok());
                    println!("udp:{}", UdpSocket::bind("0.0.0.0:0").is_ok());
                }
                """);
        assertEquals(Status.SUCCESS, r.status());
        assertEquals("tcp:false\nlisten:false\nudp:false\n", r.stdout());
    }

    @Test
    void guestSeesNoEnvironmentOrArguments() {
        ExecutionResponse r = service.execute("rust",
                "fn main() { println!(\"{} {}\", std::env::vars().count(), std::env::args().count()); }");
        assertEquals(Status.SUCCESS, r.status());
        assertEquals("0 1\n", r.stdout()); // only argv[0], the module name
    }

    // ---------- compile-time file access ----------

    @Test
    void rejectsCompileTimeFileIncludes() {
        for (String source : new String[] {
                "fn main() { println!(\"{}\", include_str!(\"/etc/passwd\")); }",
                "fn main() { println!(\"{:?}\", include_bytes!(\"/etc/passwd\")); }",
                "fn main() { include!(\"/etc/passwd\"); }",
                "macro_rules! m { ($i:ident) => { $i!(\"/etc/passwd\") } } fn main() { println!(\"{}\", m!(include_str)); }",
                "#[path = \"/etc/passwd\"] mod leak; fn main() {}",
                "#[cfg_attr(all(), path = \"/etc/passwd\")] mod leak; fn main() {}",
        }) {
            ExecutionResponse r = service.execute("rust", source);
            assertEquals(Status.COMPILE_ERROR, r.status(), source);
            assertTrue(r.stderr().contains("does not allow"), r.stderr());
            assertFalse(r.stderr().contains("root:"), "file content leaked for: " + source);
            assertNull(r.timings().compileMs(), "the compiler must not run for: " + source);
        }
    }

    @Test
    void ordinaryUseOfPathVariablesIsAllowed() {
        ExecutionResponse r = service.execute("rust", "fn main() { let path = \"a/b\"; println!(\"{}\", path); }");
        assertEquals(Status.SUCCESS, r.status());
    }

    // ---------- cleanup ----------

    @Test
    void removesWorkDirectoryAfterSuccessAndFailure() throws IOException {
        long before = workDirs();
        service.execute("rust", "fn main() { println!(\"ok\"); }");
        service.execute("rust", "fn main() { not rust }");
        service.execute("rust", "fn main() { panic!(\"x\"); }");
        service.execute("rust", "fn main() { loop { println!(\"spam\"); } }");
        assertEquals(before, workDirs());
    }

    private static long workDirs() throws IOException {
        try (Stream<Path> s = Files.list(Path.of(System.getProperty("java.io.tmpdir")))) {
            return s.filter(p -> p.getFileName().toString().startsWith("lgtm-run-")).count();
        }
    }
}
