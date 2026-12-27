# Web application handoff (subject V.1)

This covers the part of LGTM that is finished: the Playground frontend, the backend that compiles
and runs code, the sandbox limits, and IPFS publishing. It says what exists, how to run it, and
exactly what the rest of the project (Kubernetes, the observability stack, the Makefile, the
README) has to provide.

## What is done

| Subject section | Status |
|---|---|
| V.1.1 Frontend | Done: CodeMirror editor, per-language examples and drafts, Run button, spinner, compile and runtime error display, output display, IPFS share link |
| V.1.2 Backend | Done: receives code, compiles Rust to WASM (`wasm32-wasip1`), runs it in Wasmtime, captures output, uploads to IPFS, returns the result, instrumented with OpenTelemetry |
| V.1.3 Security | Done: offline execution, restricted filesystem, language-specific memory limits, 5 s time, 10 KiB combined stdout and stderr, plus request size and concurrency limits |
| V.1.4 IPFS | Done locally: source and output published as one directory, link returned. **Not confirmed:** the same CID resolving on a public gateway (see Open items) |

## Run it locally

Use Docker with a Linux kernel supporting Landlock ABI 3 or later and seccomp.
The compiler refuses to start if either restriction fails. On Kubernetes, run the
sandbox check on the target node before accepting submissions.

```bash
docker compose -f compose.dev.yaml up --build
```

- Playground: http://localhost:8088
- Grafana: http://localhost:3000 (admin / admin), a stand-in for the real stack
- IPFS gateway: http://localhost:8081, a stand-in for the real Kubo deployment

The compose file is for development. It also documents the container settings the Kubernetes
manifests should copy.

## Languages

One UI and one Spring API serve all five languages. The picker keeps separate drafts until reload.
Reset restores the active example. The API validates language IDs and chooses the published filename.

| UI | API language | File | Execution | Memory boundary |
|---|---|---|---|---|
| Rust | `rust` | main.rs | rustc and Wasmtime | 10 MiB WASM linear memory |
| C | `c` | main.c | Clang 14, wasi-libc and Wasmtime | 10 MiB WASM linear memory |
| Go | `go` | main.go | Go 1.25 wasip1/wasm and Wasmtime | 10 MiB WASM linear memory |
| Java 17 | `java` | Main.java | OpenJDK 17, class Main without a package | 32 MiB heap, 512 MiB virtual address space |
| Python | `python` | main.py | CPython 3.11 with isolated mode and site imports disabled | 64 MiB virtual address space |

Rust uses two slots by default. C, Go, Java and Python share one offline worker slot.
The API connects over a private Unix socket. The worker has no external network, uses a read-only
root and runs with UID 10001. Its compiler timeout is 18 seconds. The worker configures runtime
limits in `backend/sandbox/worker.py` and `guard.c`. Spring's Rust limit settings do not change those.
All languages share the same IPFS publishing and telemetry code.

## Application images

| Image | Build context | Listens on | Runs as |
|---|---|---|---|
| frontend | `frontend/` | 8080 (nginx, serves the app and proxies `/api/` to the backend) | uid 101 |
| backend (target `api`) | `backend/` | 8080 | uid 10001 |
| worker (target `worker`) | `backend/` | Unix socket `/worker/run.sock` only | uid 10001 |

The backend image contains the JRE, `rustc` (wasm target only), `wasmtime`, and the OpenTelemetry
Java agent (already enabled). It is about 1.45 GB because of the Rust toolchain. Versions are
pinned as build arguments at the top of `backend/Dockerfile`.

### Environment variables

| Variable | Image | Default | Set it to |
|---|---|---|---|
| `BACKEND_URL` | frontend | `http://backend:8080` | The backend Service URL |
| `LGTM_IPFS_API_URL` | backend | `http://localhost:5001` | Kubo RPC API, cluster-internal (for example `http://kubo:5001`) |
| `LGTM_IPFS_GATEWAY_URL` | backend | `http://localhost:8081` | `http://ipfs.lgtm.local` (used only to build the share link) |
| `OTEL_EXPORTER_OTLP_ENDPOINT` | backend | agent default | The collector, OTLP over HTTP (for example `http://otel-collector:4318`) |
| `OTEL_SERVICE_NAME` | backend | `lgtm-backend` | Leave as is |

Limits can be changed the same way (`LGTM_LIMITS_TIME_SECONDS`, `LGTM_LIMITS_MEMORY_BYTES`,
`LGTM_LIMITS_OUTPUT_BYTES`, `LGTM_LIMITS_CONCURRENT_RUNS`, ...). Defaults are in
`backend/src/main/resources/application.properties`.

Health check for probes: `GET /actuator/health` on the backend, `GET /` on the frontend.

## What Kubernetes has to provide

1. **Ingress:** `lgtm.local` to the frontend Service, port 8080. Nothing else is needed for the
   app: the frontend forwards `/api/` itself. Allow request bodies up to 128 kB and a read timeout
   of at least 40 s.
2. **Backend pod security.** These matter: the backend runs a compiler on untrusted source.
   - `runAsNonRoot: true`, `runAsUser: 10001`, `readOnlyRootFilesystem: true`,
     `allowPrivilegeEscalation: false`, drop all capabilities
   - an `emptyDir` mounted at `/tmp` (the only writable path; about 256 MB is plenty)
   - `automountServiceAccountToken: false`
   - no secrets mounted as files, and none in environment variables
   - memory limit about 1 GiB, CPU limit about 2
3. **NetworkPolicy for the backend:** egress only to Kubo (5001) and the collector (4318), plus
   DNS. Ingress only from the frontend.
4. **Kubo:**
   - RPC API (5001) reachable from the backend only. It is an admin API: never on the ingress.
   - Gateway (8080) exposed as `ipfs.lgtm.local`. By default Kubo redirects
     `/ipfs/<cid>` to a `<cid>.ipfs.<host>` subdomain. For the subject's
     `ipfs.lgtm.local/ipfs/<cid>` form, configure path-style access for that host
     (`Gateway.PublicGateways` with `UseSubdomains: false`).
   - Swarm port 4001 reachable from outside, or public gateways cannot fetch the content.

5. **Worker:** build the worker target and share a private writable socket directory with the API
   (read-only mount on the API side, owned by UID 10001). Provide writable temporary space for the
   worker. Preserve worker isolation. A Kubernetes sidecar shares the Pod network, so it does not
   automatically reproduce Compose's offline network setting.

## API

`POST /api/v1/executions`

```json
{ "language": "rust", "source": "fn main() { println!(\"hi\"); }" }
```

Answer for a run that started (always HTTP 200):

```json
{
  "status": "SUCCESS",
  "stdout": "hi\n",
  "stderr": "",
  "truncated": false,
  "codeHash": "sha256:9f2c...",
  "traceId": "4bf92f35...",
  "timings": { "compileMs": 412, "executeMs": 5, "ipfsMs": 142 },
  "ipfs": { "cid": "bafy...", "url": "http://ipfs.lgtm.local/ipfs/bafy..." },
  "warning": null
}
```

- `status`: `SUCCESS`, `COMPILE_ERROR`, `RUNTIME_ERROR`, `TIMEOUT`, `MEMORY_LIMIT`,
  `OUTPUT_LIMIT`, `INTERNAL_ERROR`
- `ipfs` is set only for `SUCCESS`. If the upload fails the run stays `SUCCESS`, `ipfs` is null
  and `warning` explains.
- Requests that never start: 400 (bad body or language), 411 (no Content-Length),
  413 (source over 64 kB or body over 128 kB), 429 (selected runtime busy).
- HTTP 503 indicates an unavailable language worker.

## Telemetry the backend emits

Everything goes out over OTLP from the OpenTelemetry Java agent: traces, metrics and logs.

**Spans** (one trace per request):

| Span | Notes |
|---|---|
| `POST /api/v1/executions` | Root. Attributes `code.language`, `code.hash`, `execution.status`, and `ipfs.cid` on success |
| `compile` | `code.hash`. Error status on compile failure |
| `execute` | `code.hash`, `execution.status`, `output.truncated`. Error status on any failure |
| `ipfs.upload` | `code.hash`, `ipfs.cid`. Only for successful runs. Has a child HTTP client span |

Failed runs set error status on the failing span and on the root.

**Metrics** (Prometheus names):

| Metric | Labels | Use |
|---|---|---|
| `lgtm_executions_total` | `outcome` = `success` or `failure`; `status` | Successful, failed and total executions |
| `lgtm_execution_duration_seconds` (histogram) | `phase` = `compile`, `execute`, `ipfs` | Duration panels. Carries exemplars with `trace_id` |
| `lgtm_executions_rejected_total` | none | Requests refused with 429 |

Example queries:

```promql
sum(increase(lgtm_executions_total{outcome="success"}[$__range]))
sum(increase(lgtm_executions_total{outcome="failure"}[$__range]))
sum(increase(lgtm_executions_total[$__range]))
histogram_quantile(0.95, sum by (le) (rate(lgtm_execution_duration_seconds_bucket{phase="execute"}[5m])))
```

**Logs:** every log line written during a request carries `trace_id` and `span_id`, so
"Logs for this span" works once Grafana's Tempo data source has a trace-to-logs link to Loki.

**What the observability side has to configure:** exemplar storage in Prometheus or Mimir, the
exemplar link from the Prometheus data source to Tempo, and the trace-to-logs link from Tempo to
Loki. With the `grafana/otel-lgtm` stand-in all three already work, which is a quick way to
check dashboards against real data.

## How the Rust sandbox works

- The backend writes the source to a fresh temp directory, runs `rustc` there, then runs
  `wasmtime run` on the result. The child environment is cleared except for the compiler's TMPDIR.
- The Docker image routes rustc through `/usr/local/bin/compiler`. Landlock allows file reads
  in the current work directory, Rust toolchain, architecture-specific system libraries and
  selected devices. Writes are confined to the work directory and /dev/null. Seccomp blocks
  socket creation and io_uring setup. The linker inherits both restrictions. This does not
  hide all filesystem metadata. Keep the existing container restrictions and avoid secrets.
- Do not override LGTM_RUSTC_BIN with a bare rustc in a deployment. Local Maven tests
  using host rustc do not exercise the Docker sandbox.
- Wasmtime is started with no directory and no network flags, a 5 s timeout and a 10 MB memory
  cap. The backend also kills the process if it is still alive one second after the limit, or as
  soon as stdout and stderr together exceed 10,240 bytes. The readers share a synchronized
  byte budget. Compiler diagnostics retain their separate 16 KiB per-stream caps.
- At most 2 Rust executions run at once. Extra requests get 429 instead of queueing.
- The temp directory is deleted after every run, whatever the outcome.
- Program output is displayed as text in the browser, never as HTML.
- Only two files are ever published to IPFS: the language source file and `output.txt`. Failed runs publish
  nothing.

## Tests

```bash
cd backend
LGTM_RUSTC_BIN="$(rustup which rustc)" ./mvnw test   # needs rustc (wasm32-wasip1) and wasmtime
```

29 backend tests cover normal runs, each limit, filesystem and
network denial, cleanup, request rejection, the 429 burst, and the IPFS publishing rules.
The output tests cover exactly 10,240 combined bytes and one byte over.

From the repository root, the first command exercises the worker offline. The second publishes
the five demo programs and compares their source and output with local Kubo.

```bash
docker compose -f compose.dev.yaml exec -T worker python3 - < backend/tests/test_worker.py
python3 backend/tests/test_api.py
```

## Verify the deployed Rust compiler and IPFS

Run from the repository root after building. The first check compiles and runs a normal
program, then checks that rustc cannot read a synthetic file in another work directory.
The second starts a fresh local Kubo peer without shared storage or bootstrap peers and
checks both file hashes after transfer over the Compose network. This can demonstrate
peer-to-peer transfer on campus. The third tests an actual public HTTPS gateway.
Use the directory CID from a successful run. A gateway returning an HTML page fails the check.

```bash
docker compose -f compose.dev.yaml run --rm -T --no-deps --entrypoint sh backend < backend/sandbox/check.sh
CID=bafybeibfiim6d2h4tydapbbe6xelhet5jtv3rgovgfthvbkxnmfilsbrcu  # bundled example, or substitute your run’s directory CID
sh scripts/check-ipfs.sh "$CID" --local-peer
sh scripts/check-ipfs.sh "$CID" https://ipfs.io
```

For a browser-only gateway, open `https://ipfs.io/ipfs/<CID>/` on another network and
verify both main.rs and output.txt. A provider announcement alone does not prove retrieval.
Inspect advertised addresses with `docker compose -f compose.dev.yaml exec ipfs ipfs id`.
If the only public addresses contain /p2p-circuit, check direct inbound reachability
with the network owner. Compose already publishes swarm port 4001 on TCP and UDP.
Keep the admin API on port 5001 internal. See [IPFS NAT guidance](https://docs.ipfs.tech/how-to/nat-configuration/).

## Open items

1. **Public gateway access remains unverified.** The sample directory was retrievable by a
   second local node. Public routing found a provider, but direct HTTP checks did not return
   both files. Explain network limitations at the defence if necessary.
2. **Source filtering.** The text check still rejects some valid code containing "include".
   It is an early diagnostic. The Docker compiler launcher enforces file access independently.
3. **Share links use `LGTM_IPFS_GATEWAY_URL`.** Until it is set to `http://ipfs.lgtm.local`,
   links point at `localhost:8081`.
4. **Not done here, by agreement:** `k8s/` manifests, `dashboards/`, the Makefile, and the root
   `README.md` (which the subject requires, including a description of how AI was used).
   AI assistance was used for the design, code and tests of this part; that needs to be stated
   there.
