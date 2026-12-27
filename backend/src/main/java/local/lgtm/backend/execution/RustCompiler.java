package local.lgtm.backend.execution;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Turns main.rs in the work directory into main.wasm (WASI preview 1). */
@Component
public class RustCompiler {

    static final String SOURCE_FILE = "main.rs";
    static final String MODULE_FILE = "main.wasm";
    /** Compiler diagnostics can be long; this is separate from the program output limit. */
    private static final int DIAGNOSTICS_CAP_BYTES = 16 * 1024;

    private final String rustcBin;
    private final Limits limits;

    public RustCompiler(@Value("${lgtm.rustc.bin}") String rustcBin, Limits limits) {
        this.rustcBin = rustcBin;
        this.limits = limits;
    }

    SandboxedProcess.Output compile(Path workDir) throws IOException, InterruptedException {
        // Relative file names + cwd keep host paths out of the diagnostics we show to users.
        return SandboxedProcess.run(
                // opt-level=1 compiles faster than -O; stripping cuts the module from ~2 MB to ~100 kB,
                // which also makes wasmtime start faster.
                List.of(rustcBin, "--target", "wasm32-wasip1", "--edition", "2021",
                        "-C", "opt-level=1", "-C", "strip=symbols",
                        "--color", "never", SOURCE_FILE, "-o", MODULE_FILE),
                workDir,
                Map.of("TMPDIR", workDir.toString()),
                limits.compileSeconds(),
                DIAGNOSTICS_CAP_BYTES,
                false);
    }
}
