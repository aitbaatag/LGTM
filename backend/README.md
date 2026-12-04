# Backend

Receives code via API, compiles it to WASM, runs it in a WASI runtime with
sandbox limits, uploads code + output to IPFS, and emits OpenTelemetry
traces, metrics and logs.

Telemetry contract (to be agreed between dev and devops):

- OTLP endpoint: `otel-collector.lgtm.svc:4317`
- Spans: `http.request` (root), `compile`, `execute`, `ipfs.upload`
- Span attributes: `code.hash`, `ipfs.cid`, `language`, `status`
- Metrics: `executions_total`, `executions_success_total`, `executions_failed_total`
- Logs: JSON with `trace_id` and `span_id`
