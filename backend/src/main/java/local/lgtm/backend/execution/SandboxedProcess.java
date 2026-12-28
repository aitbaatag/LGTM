package local.lgtm.backend.execution;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Runs one child process with an empty environment, a working directory,
 * a wall-clock limit and a cap on captured output. Used for both rustc and wasmtime.
 */
final class SandboxedProcess {

    record Output(int exitCode, boolean timedOut, String stdout, String stderr, boolean truncated, long ms) {}

    private SandboxedProcess() {}

    /**
     * @param killOnOverflow true: stop the child as soon as it prints more than the cap
     *                       (untrusted programs); false: keep reading and just drop the rest.
     */
    static Output run(List<String> command, Path workDir, Map<String, String> env,
                      long timeoutSeconds, int outputCapBytes, boolean killOnOverflow)
            throws IOException, InterruptedException {
        ProcessBuilder pb = new ProcessBuilder(command).directory(workDir.toFile());
        pb.environment().clear();
        pb.environment().putAll(env);

        long start = System.nanoTime();
        Process process = pb.start();
        process.getOutputStream().close(); // the child gets no stdin

        try (ExecutorService readers = Executors.newVirtualThreadPerTaskExecutor()) {
            // Guest output shares one allowance. Compiler diagnostics keep independent caps.
            OutputBudget stdoutBudget = new OutputBudget(outputCapBytes, killOnOverflow ? process : null);
            OutputBudget stderrBudget = killOnOverflow ? stdoutBudget : new OutputBudget(outputCapBytes, null);
            Future<Captured> out = readers.submit(
                    () -> capture(process.getInputStream(), stdoutBudget));
            Future<Captured> err = readers.submit(
                    () -> capture(process.getErrorStream(), stderrBudget));

            boolean finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly().waitFor();
            }
            Captured stdout = get(out);
            Captured stderr = get(err);
            long ms = (System.nanoTime() - start) / 1_000_000;
            return new Output(finished ? process.exitValue() : -1, !finished,
                    stdout.text(), stderr.text(), stdout.truncated() || stderr.truncated(), ms);
        } finally {
            process.destroyForcibly();
        }
    }

    private static final class OutputBudget {
        private int remaining;
        private final Process stopOnOverflow;
        private boolean exceeded;

        OutputBudget(int cap, Process stopOnOverflow) {
            this.remaining = cap;
            this.stopOnOverflow = stopOnOverflow;
        }

        synchronized int reserve(int bytes) {
            int allowed = Math.min(bytes, remaining);
            remaining -= allowed;
            if (allowed < bytes && !exceeded) {
                exceeded = true;
                if (stopOnOverflow != null) stopOnOverflow.destroyForcibly();
            }
            return allowed;
        }
    }

    /** Drain both pipes concurrently, reserving bytes before decoding UTF-8. */
    private static Captured capture(InputStream in, OutputBudget budget) {
        ByteArrayOutputStream kept = new ByteArrayOutputStream();
        boolean truncated = false;
        byte[] buf = new byte[4096];
        int n;
        try {
            while ((n = in.read(buf)) != -1) {
                int allowed = budget.reserve(n);
                truncated |= allowed < n;
                kept.write(buf, 0, allowed);
            }
        } catch (IOException e) {
            // Killing the child closes its pipes mid-read. What was captured so far still counts.
        }
        return new Captured(kept.toString(StandardCharsets.UTF_8), truncated);
    }

    private static Captured get(Future<Captured> f) throws InterruptedException {
        try {
            return f.get(2, TimeUnit.SECONDS);
        } catch (ExecutionException | TimeoutException e) {
            return new Captured("", false);
        }
    }

    private record Captured(String text, boolean truncated) {}
}
