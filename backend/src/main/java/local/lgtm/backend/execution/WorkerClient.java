package local.lgtm.backend.execution;

import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.context.Scope;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.StandardProtocolFamily;
import java.net.UnixDomainSocketAddress;
import java.nio.channels.Channels;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import local.lgtm.backend.execution.ExecutionResponse.Status;
import local.lgtm.backend.execution.ExecutionResponse.Timings;

/** Local protocol for the offline C, Go, Java and Python worker. */
final class WorkerClient {
    private final ExecutionMetrics metrics;
    private final Tracer tracer;

    WorkerClient(ExecutionMetrics metrics, Tracer tracer) {
        this.metrics = metrics;
        this.tracer = tracer;
    }

    private record Phase(Status status, long ms, String out, String err) {}

    // A bounded binary frame is returned after each phase, over a local Unix socket only.
    private Phase phase(DataInputStream input, String name, String hash) throws IOException {
        Span span = tracer.spanBuilder(name)
                .setAttribute("code.hash", hash).startSpan();
        try (Scope ignored = span.makeCurrent()) {
            Status status;
            try {
                status = Status.valueOf(input.readUTF());
            } catch (IllegalArgumentException invalid) {
                throw new IOException("Unknown worker status", invalid);
            }
            long ms = input.readInt();
            String out = text(input);
            String err = text(input);
            metrics.recordPhase(name, ms);
            if (status != Status.SUCCESS) span.setStatus(StatusCode.ERROR, status.name());
            return new Phase(status, ms, out, err);
        } catch (IOException e) {
            span.setStatus(StatusCode.ERROR);
            throw e;
        } finally { span.end(); }
    }

    private String text(DataInputStream input) throws IOException {
        int n = input.readInt();
        if (n < 0 || n > 65536) throw new IOException("Invalid worker frame");
        byte[] bytes = new byte[n];
        input.readFully(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    ExecutionResponse run(String lang, String source, String hash, String trace)
            throws IOException {
        byte[] bytes = source.getBytes(StandardCharsets.UTF_8);
        Phase compile, run;
        try (SocketChannel socket = SocketChannel.open(StandardProtocolFamily.UNIX)) {
            Thread watchdog = Thread.startVirtualThread(() -> {
                try {
                    Thread.sleep(Duration.ofSeconds(35));
                    socket.close();
                } catch (InterruptedException | IOException ignored) { }
            });
            try {
                socket.connect(UnixDomainSocketAddress.of("/worker/run.sock"));
                DataOutputStream output = new DataOutputStream(Channels.newOutputStream(socket));
                output.writeUTF(lang);
                output.writeInt(bytes.length);
                output.write(bytes);
                DataInputStream input = new DataInputStream(Channels.newInputStream(socket));
                compile = phase(input, "compile", hash);
                if (compile.status != Status.SUCCESS)
                    return new ExecutionResponse(compile.status, "", compile.err, false, hash, trace,
                            new Timings(compile.ms, null));
                output.writeByte(1);
                run = phase(input, "execute", hash);
            } finally { watchdog.interrupt(); }
        }
        return new ExecutionResponse(run.status, run.out, run.err, run.status == Status.OUTPUT_LIMIT,
                hash, trace, new Timings(compile.ms, run.ms));
    }
}
