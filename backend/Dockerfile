# syntax=docker/dockerfile:1

# ---------- build the jar ----------
FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY mvnw pom.xml ./
COPY .mvn .mvn
RUN ./mvnw -q -B dependency:go-offline
COPY src src
# The tests need rustc and wasmtime; they are run outside the image build (./mvnw test).
RUN ./mvnw -q -B -DskipTests package

# ---------- toolchain: rustc (wasm32-wasip1 only), wasmtime, OpenTelemetry agent ----------
FROM debian:bookworm-slim AS tools
ARG RUST_VERSION=1.100.1
ARG WASMTIME_VERSION=51.0.1
ARG OTEL_AGENT_VERSION=2.34.0
ARG TARGETARCH
RUN apt-get update && apt-get install -y --no-install-recommends ca-certificates curl xz-utils \
    && rm -rf /var/lib/apt/lists/*
ENV RUSTUP_HOME=/opt/rustup CARGO_HOME=/opt/cargo
RUN curl -sSf https://sh.rustup.rs | sh -s -- -y --no-modify-path --profile minimal \
        --default-toolchain ${RUST_VERSION} --target wasm32-wasip1 \
    # A fixed path for the real compiler, without the rustup proxy.
    && mv "$(dirname "$(dirname "$(/opt/cargo/bin/rustup which rustc)")")" /opt/rust \
    # The standard library for Linux is not needed: this compiler only ever targets wasm32-wasip1.
    && rm -f /opt/rust/lib/rustlib/*-unknown-linux-gnu/lib/*.rlib \
    && rm -rf /opt/rust/share
RUN case "${TARGETARCH}" in arm64) A=aarch64 ;; *) A=x86_64 ;; esac \
    && curl -sSfL "https://github.com/bytecodealliance/wasmtime/releases/download/v${WASMTIME_VERSION}/wasmtime-v${WASMTIME_VERSION}-${A}-linux.tar.xz" \
       | tar -xJ --strip-components=1 -C /usr/local/bin --wildcards '*/wasmtime'
RUN curl -sSfL -o /opentelemetry-javaagent.jar \
    "https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases/download/v${OTEL_AGENT_VERSION}/opentelemetry-javaagent.jar"

FROM debian:bookworm-slim AS sandbox
RUN apt-get update && apt-get install -y --no-install-recommends gcc libc6-dev linux-libc-dev
COPY sandbox/compiler.c /src/compiler.c
RUN gcc -O2 -Wall -Wextra -Werror /src/compiler.c -o /compiler

# ---------- offline worker for C, Go, Java and Python ----------
FROM golang:1.25-bookworm AS worker-tools
RUN apt-get update && apt-get install -y --no-install-recommends clang-14 lld-14 wasi-libc libclang-rt-14-dev-wasm32 openjdk-17-jdk-headless python3 libseccomp-dev && rm -rf /var/lib/apt/lists/*
RUN ln -s "$(dirname "$(dirname "$(readlink -f /usr/bin/javac)")")" /opt/java17
ENV GOOS=wasip1 GOARCH=wasm CGO_ENABLED=0 GOCACHE=/opt/go-cache GOTOOLCHAIN=local GOPROXY=off
RUN go build fmt strings math sort encoding/json time

FROM worker-tools AS worker
COPY --from=tools /usr/local/bin/wasmtime /usr/local/bin/wasmtime
COPY sandbox/guard.c /src/guard.c
RUN gcc -O2 -Wall -Werror /src/guard.c -lseccomp -o /usr/local/bin/guard && mkdir /worker && touch /worker/.init && chown -R 10001:10001 /worker
COPY sandbox/worker.py /srv/worker.py
USER 10001:10001
ENTRYPOINT ["/usr/bin/python3","-IB","/srv/worker.py"]

# ---------- runtime ----------
FROM eclipse-temurin:21-jre AS api
COPY --from=sandbox /compiler /usr/local/bin/compiler
RUN groupadd --system --gid 10001 lgtm \
    && useradd --system --uid 10001 --gid 10001 --no-create-home --shell /usr/sbin/nologin lgtm
COPY --from=tools /opt/rust /opt/rust
COPY --from=tools /usr/local/bin/wasmtime /usr/local/bin/wasmtime
COPY --from=tools /opentelemetry-javaagent.jar /app/opentelemetry-javaagent.jar
COPY --from=build /src/target/backend-0.0.1-SNAPSHOT.jar /app/backend.jar

ENV LGTM_RUSTC_BIN=/usr/local/bin/compiler \
    LGTM_WASMTIME_BIN=/usr/local/bin/wasmtime \
    OTEL_SERVICE_NAME=lgtm-backend \
    JAVA_TOOL_OPTIONS="-javaagent:/app/opentelemetry-javaagent.jar -Djava.io.tmpdir=/tmp"

USER 10001
WORKDIR /tmp
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/backend.jar"]
