package local.lgtm.backend.execution;

import io.opentelemetry.api.GlobalOpenTelemetry;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Scope;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.stream.Stream;
import local.lgtm.backend.execution.ExecutionResponse.IpfsLink;
import local.lgtm.backend.execution.ExecutionResponse.Status;
import local.lgtm.backend.execution.ExecutionResponse.Timings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** One execution: hash the source, compile it, run it, record telemetry, clean up. */
@Service
public class ExecutionService {

    private static final Logger log = LoggerFactory.getLogger(ExecutionService.class);

    private final Tracer tracer = GlobalOpenTelemetry.getTracer("lgtm-backend");
    private final RustCompiler compiler;
    private final WasmRunner runner;
    private final ExecutionMetrics metrics;
    private final IpfsClient ipfs;
    private final Limits limits;
    private static final Map<String, String> FILES = Map.of(
            "rust", RustCompiler.SOURCE_FILE, "c", "main.c", "go", "main.go",
            "java", "Main.java", "python", "main.py");
    private final Semaphore rustSlots;
    private final Semaphore workerSlot = new Semaphore(1);
    private final WorkerClient worker;

    static boolean supports(String language) {
        return language != null && FILES.containsKey(language);
    }

    public ExecutionService(RustCompiler compiler, WasmRunner runner, ExecutionMetrics metrics,
                            IpfsClient ipfs, Limits limits) {
        this.compiler = compiler;
        this.ipfs = ipfs;
        this.runner = runner;
        this.metrics = metrics;
        this.limits = limits;
        this.worker = new WorkerClient(metrics, tracer);
        this.rustSlots = new Semaphore(limits.concurrentRuns());
    }

    // Reserve capacity for the selected runtime without queueing submissions.
    public ExecutionResponse execute(String language, String source) {
        Span.current().setAttribute("code.language", language);
        Semaphore slots = language.equals("rust") ? rustSlots : workerSlot;
        if (!slots.tryAcquire()) {
            metrics.countRejected();
            Span.current().setAttribute("execution.rejected", true);
            log.warn("execution rejected: no capacity for {}", language);
            throw new BusyException();
        }
        try {
            return executeInSlot(language, source);
        } finally {
            slots.release();
        }
    }

    private ExecutionResponse executeInSlot(String language, String source) {
        String codeHash = sha256(source);
        Span root = Span.current(); // the HTTP request span created by the OpenTelemetry agent
        root.setAttribute("code.hash", codeHash);
        String traceId = root.getSpanContext().isValid() ? root.getSpanContext().getTraceId() : null;

        ExecutionResponse response;
        try {
            response = language.equals("rust")
                    ? runRust(source, codeHash, traceId, root)
                    : worker.run(language, source, codeHash, traceId);
        } catch (IOException e) {
            root.recordException(e).setStatus(StatusCode.ERROR, "Language worker unavailable");
            root.setAttribute("execution.status", Status.INTERNAL_ERROR.name());
            metrics.countExecution(Status.INTERNAL_ERROR);
            log.error("worker failed language={} code.hash={}", language, codeHash, e);
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Language worker unavailable");
        }

        if (response.status() == Status.SUCCESS) {
            response = publish(FILES.get(language), source, response, root);
        }

        if (response.status() != Status.SUCCESS) {
            root.setStatus(StatusCode.ERROR, response.status().name());
        }
        root.setAttribute("execution.status", response.status().name());
        metrics.countExecution(response.status());
        log.info("execution finished status={} code.hash={} compileMs={} executeMs={} ipfsMs={}",
                response.status(), codeHash, response.timings().compileMs(), response.timings().executeMs(),
                response.timings().ipfsMs());
        return response;
    }

    private ExecutionResponse runRust(String source, String codeHash, String traceId, Span root) {
        Path workDir = null;
        ExecutionResponse response;
        try {
            workDir = Files.createTempDirectory("lgtm-run-");
            Files.writeString(workDir.resolve(RustCompiler.SOURCE_FILE), source, StandardCharsets.UTF_8);
            String blocked = SourcePolicy.firstViolation(source);
            if (blocked != null) {
                log.warn("source rejected by policy code.hash={} reason={}", codeHash, blocked);
                response = new ExecutionResponse(Status.COMPILE_ERROR, "", blocked, false, codeHash, traceId,
                        new Timings(null, null));
            } else {
                response = compileAndRun(workDir, codeHash, traceId);
            }
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            root.recordException(e);
            log.error("execution pipeline failed code.hash={}", codeHash, e);
            response = new ExecutionResponse(Status.INTERNAL_ERROR, "",
                    "The server could not run this code. Try again.", false, codeHash, traceId,
                    new Timings(null, null));
        } finally {
            deleteQuietly(workDir);
        }

        return response;
    }

    /**
     * Publishes the source and its output as one IPFS directory. Only successful runs get here.
     * A failed upload does not turn a successful run into a failure: the user still gets the
     * output, with a warning instead of a link, and the span is marked as an error.
     */
    private ExecutionResponse publish(String filename, String source, ExecutionResponse run, Span root) {
        Span span = tracer.spanBuilder("ipfs.upload").setAttribute("code.hash", run.codeHash()).startSpan();
        long start = System.nanoTime();
        try (Scope ignored = span.makeCurrent()) {
            String cid = ipfs.publish(filename, source, run.stdout());
            long ms = (System.nanoTime() - start) / 1_000_000;
            metrics.recordPhase("ipfs", ms);
            span.setAttribute("ipfs.cid", cid);
            root.setAttribute("ipfs.cid", cid); // lets a trace be found by its CID
            log.info("published to ipfs cid={} code.hash={} ms={}", cid, run.codeHash(), ms);
            return new ExecutionResponse(run.status(), run.stdout(), run.stderr(), run.truncated(),
                    run.codeHash(), run.traceId(),
                    new Timings(run.timings().compileMs(), run.timings().executeMs(), ms),
                    new IpfsLink(cid, ipfs.linkFor(cid)), null);
        } catch (IOException | InterruptedException | RuntimeException e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            long ms = (System.nanoTime() - start) / 1_000_000;
            metrics.recordPhase("ipfs", ms);
            span.recordException(e);
            span.setStatus(StatusCode.ERROR, "ipfs upload failed");
            log.error("ipfs upload failed code.hash={}", run.codeHash(), e);
            return new ExecutionResponse(run.status(), run.stdout(), run.stderr(), run.truncated(),
                    run.codeHash(), run.traceId(),
                    new Timings(run.timings().compileMs(), run.timings().executeMs(), ms),
                    null, "The code ran, but it could not be published to IPFS, so there is no share link.");
        } finally {
            span.end();
        }
    }

    private ExecutionResponse compileAndRun(Path workDir, String codeHash, String traceId)
            throws IOException, InterruptedException {

        SandboxedProcess.Output compiled;
        Span compileSpan = tracer.spanBuilder("compile").setAttribute("code.hash", codeHash).startSpan();
        try (Scope ignored = compileSpan.makeCurrent()) {
            compiled = compiler.compile(workDir);
            metrics.recordPhase("compile", compiled.ms());
            if (compiled.timedOut() || compiled.exitCode() != 0) {
                compileSpan.setStatus(StatusCode.ERROR, compiled.timedOut() ? "compile timeout" : "compile error");
                log.warn("compilation failed code.hash={} timedOut={}", codeHash, compiled.timedOut());
            }
        } finally {
            compileSpan.end();
        }
        if (compiled.timedOut()) {
            return new ExecutionResponse(Status.COMPILE_ERROR, "",
                    "Compilation took too long and was stopped.", false, codeHash, traceId,
                    new Timings(compiled.ms(), null));
        }
        if (compiled.exitCode() != 0) {
            return new ExecutionResponse(Status.COMPILE_ERROR, "", compiled.stderr(), compiled.truncated(),
                    codeHash, traceId, new Timings(compiled.ms(), null));
        }

        SandboxedProcess.Output ran;
        Status status;
        Span executeSpan = tracer.spanBuilder("execute").setAttribute("code.hash", codeHash).startSpan();
        try (Scope ignored = executeSpan.makeCurrent()) {
            ran = runner.run(workDir);
            metrics.recordPhase("execute", ran.ms());
            if (ran.truncated()) {
                status = Status.OUTPUT_LIMIT; // the process was killed when it crossed the cap
            } else if (WasmRunner.hitTimeLimit(ran)) {
                status = Status.TIMEOUT;
            } else if (WasmRunner.hitMemoryLimit(ran)) {
                status = Status.MEMORY_LIMIT;
            } else if (ran.exitCode() != 0) {
                status = Status.RUNTIME_ERROR;
            } else {
                status = Status.SUCCESS;
            }
            executeSpan.setAttribute("execution.status", status.name());
            executeSpan.setAttribute("output.truncated", ran.truncated());
            if (status != Status.SUCCESS) {
                executeSpan.setStatus(StatusCode.ERROR, status.name());
                log.warn("execution failed status={} code.hash={}", status, codeHash);
            }
        } finally {
            executeSpan.end();
        }

        String stderr = switch (status) {
            case TIMEOUT -> "Stopped: the program ran longer than " + limits.timeSeconds() + " seconds.\n";
            case MEMORY_LIMIT -> "Stopped: the program needed more than "
                    + limits.memoryBytes() / (1024 * 1024) + " MB of memory.\n";
            case OUTPUT_LIMIT -> "Stopped: the program printed more than "
                    + limits.outputBytes() / 1024 + " kB.\n";
            case SUCCESS -> ran.stderr();
            default -> WasmRunner.programStderr(ran.stderr());
        };
        return new ExecutionResponse(status, ran.stdout(), stderr, ran.truncated(), codeHash, traceId,
                new Timings(compiled.ms(), ran.ms()));
    }

    static String sha256(String source) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(source.getBytes(StandardCharsets.UTF_8));
            return "sha256:" + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void deleteQuietly(Path dir) {
        if (dir == null) {
            return;
        }
        try (Stream<Path> files = Files.walk(dir)) {
            files.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        } catch (IOException e) {
            log.warn("could not clean up {}", dir, e);
        }
    }
}
