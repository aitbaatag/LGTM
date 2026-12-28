#!/bin/sh
# Local development: build and run the backend with the OpenTelemetry agent.
# Expects the telemetry container: docker start lgtm-dev
set -e
cd "$(dirname "$0")"
# Homebrew's rustup is not on the PATH; point at the real compiler if it is there.
if [ -z "$LGTM_RUSTC_BIN" ] && [ -x /opt/homebrew/opt/rustup/bin/rustup ]; then
  LGTM_RUSTC_BIN="$(/opt/homebrew/opt/rustup/bin/rustup which rustc)"
  export LGTM_RUSTC_BIN
fi
./mvnw -q -DskipTests package
OTEL_SERVICE_NAME=lgtm-backend \
OTEL_EXPORTER_OTLP_ENDPOINT=http://localhost:4318 \
OTEL_METRIC_EXPORT_INTERVAL=5000 \
exec java -javaagent:otel/opentelemetry-javaagent.jar -jar target/backend-0.0.1-SNAPSHOT.jar
