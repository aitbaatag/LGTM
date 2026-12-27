package local.lgtm.backend.execution;

public record ExecutionResponse(
        Status status,
        String stdout,
        String stderr,
        boolean truncated,
        String codeHash,
        String traceId,
        Timings timings,
        IpfsLink ipfs,
        String warning) {

    ExecutionResponse(Status status, String stdout, String stderr, boolean truncated, String codeHash,
                      String traceId, Timings timings) {
        this(status, stdout, stderr, truncated, codeHash, traceId, timings, null, null);
    }

    public enum Status {
        SUCCESS, COMPILE_ERROR, RUNTIME_ERROR, TIMEOUT, MEMORY_LIMIT, OUTPUT_LIMIT, INTERNAL_ERROR
    }

    /** A phase that did not run is null. */
    public record Timings(Long compileMs, Long executeMs, Long ipfsMs) {

        Timings(Long compileMs, Long executeMs) {
            this(compileMs, executeMs, null);
        }
    }

    /** Present only when a successful run was published. */
    public record IpfsLink(String cid, String url) {}
}
