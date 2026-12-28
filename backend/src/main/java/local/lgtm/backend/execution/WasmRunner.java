package local.lgtm.backend.execution;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Runs main.wasm in a separate wasmtime process.
 * No --dir and no -S network flags are passed, so the guest gets no
 * filesystem and no network. Killing the process is the whole cleanup.
 */
@Component
public class WasmRunner {

    /** wasmtime's own error report starts on a line like this and may contain host paths. */
    private static final Pattern RUNTIME_REPORT = Pattern.compile("(?m)^Error: failed to ");

    private final String wasmtimeBin;
    private final Limits limits;

    public WasmRunner(@Value("${lgtm.wasmtime.bin}") String wasmtimeBin, Limits limits) {
        this.wasmtimeBin = wasmtimeBin;
        this.limits = limits;
    }

    SandboxedProcess.Output run(Path workDir) throws IOException, InterruptedException {
        return SandboxedProcess.run(
                List.of(wasmtimeBin, "run",
                        // No compilation cache: it would need a writable home directory,
                        // and the container filesystem is read-only.
                        "-C", "cache=n",
                        "-W", "timeout=" + limits.timeSeconds() + "s",
                        "-W", "max-memory-size=" + limits.memoryBytes(),
                        RustCompiler.MODULE_FILE),
                workDir,
                Map.of(),
                limits.timeSeconds() + 1, // backstop if wasmtime's own timeout does not fire
                limits.outputBytes(),
                true);
    }

    /** Rust aborts with this message when the allocator cannot grow past max-memory-size. */
    static boolean hitMemoryLimit(SandboxedProcess.Output out) {
        return out.stderr().contains("memory allocation of") && out.stderr().contains("bytes failed");
    }

    /**
     * Keeps what the program itself wrote to stderr and drops wasmtime's own report
     * (module path and a backtrace of stripped function numbers), which is noise for users.
     */
    static String programStderr(String stderr) {
        Matcher runtimeReport = RUNTIME_REPORT.matcher(stderr);
        if (!runtimeReport.find()) {
            return stderr;
        }
        int cut = runtimeReport.start();
        String own = stderr.substring(0, cut).stripTrailing();
        String reason = stderr.lines()
                .map(String::strip)
                .filter(l -> l.contains("wasm trap:"))
                .map(l -> l.substring(l.indexOf("wasm trap:")))
                .findFirst()
                .orElse("the program stopped abnormally");
        return (own.isEmpty() ? "" : own + "\n") + "Stopped: " + reason + "\n";
    }

    /** wasmtime reports its own timeout as an "interrupt" trap on stderr. */
    static boolean hitTimeLimit(SandboxedProcess.Output out) {
        return out.timedOut() || out.stderr().contains("wasm trap: interrupt");
    }
}
