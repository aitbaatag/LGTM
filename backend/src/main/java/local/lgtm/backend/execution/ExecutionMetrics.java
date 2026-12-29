package local.lgtm.backend.execution;

import io.opentelemetry.api.GlobalOpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.metrics.DoubleHistogram;
import io.opentelemetry.api.metrics.LongCounter;
import io.opentelemetry.api.metrics.Meter;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * In Prometheus these appear as:
 *   lgtm_executions_total{outcome="success|failure", status="..."}
 *   lgtm_execution_duration_seconds_bucket{phase="compile|execute", ...}
 * Total executions = sum over outcome. Histograms recorded inside a span carry exemplars.
 */
@Component
public class ExecutionMetrics {

    private static final AttributeKey<String> OUTCOME = AttributeKey.stringKey("outcome");
    private static final AttributeKey<String> STATUS = AttributeKey.stringKey("status");
    private static final AttributeKey<String> PHASE = AttributeKey.stringKey("phase");

    private final LongCounter executions;
    private final DoubleHistogram duration;
    private final LongCounter rejected;

    public ExecutionMetrics() {
        Meter meter = GlobalOpenTelemetry.getMeter("lgtm-backend");
        executions = meter.counterBuilder("lgtm.executions")
                .setDescription("Code executions requested through the playground")
                .build();
        duration = meter.histogramBuilder("lgtm.execution.duration")
                .setDescription("Time spent in each phase of an execution")
                .setUnit("s").setExplicitBucketBoundariesAdvice(
            List.of(0.005, 0.01, 0.025, 0.05, 0.1, 0.25, 0.5, 1.0, 2.5, 5.0, 10.0))
                .build();
        rejected = meter.counterBuilder("lgtm.executions.rejected")
                .setDescription("Requests turned away because all run slots were busy")
                .build();
    }

    void countRejected() {
        rejected.add(1);
    }

    void countExecution(ExecutionResponse.Status status) {
        String outcome = status == ExecutionResponse.Status.SUCCESS ? "success" : "failure";
        executions.add(1, Attributes.of(OUTCOME, outcome, STATUS, status.name()));
    }

    void recordPhase(String phase, long ms) {
        duration.record(ms / 1000.0, Attributes.of(PHASE, phase));
    }
}
