package local.lgtm.backend.execution;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("lgtm.limits")
public record Limits(
        int sourceBytes,
        int requestBytes,
        int concurrentRuns,
        long compileSeconds,
        long timeSeconds,
        long memoryBytes,
        int outputBytes) {}
