*This project has been created as part of the 42 curriculum by kait-baa, mmadC.*

# LGTM - Looks Good To Monitor

## Description

TODO: goal of the project and a short overview.

A code playground: users write code, the backend compiles it to WebAssembly,
runs it in a sandboxed WASI runtime, uploads code + output to IPFS and returns
a shareable link. Every step is observed with OpenTelemetry and visualised in
Grafana (Loki, Tempo, Mimir/Prometheus).

## Instructions

Requirements: a fresh Linux VM with sudo access and internet access.

```bash
make install   # install required packages
make deploy    # create the cluster and deploy the whole infrastructure
make hosts     # add lgtm.local entries to /etc/hosts
```

| Service | URL |
|---------|-----|
| Web application | http://lgtm.local |
| Grafana | http://grafana.lgtm.local |
| IPFS gateway | http://ipfs.lgtm.local |

Other targets: `make status`, `make clean`, `make re`.

## Architecture

LGTM is a code playground (write code, compile to WebAssembly, run in a sandbox,
share the result through IPFS) whose every step is observed with OpenTelemetry
and visualised in Grafana. Everything runs in one VM, on a local Kubernetes
cluster created with kind.

### 1. Network path

A request enters the VM on ports 80/443. Docker forwards them to the kind node,
where Traefik (the ingress controller) picks the service from the hostname.

![Network path from browser to services](docs/diagrams/network-path.svg)

### 2. Telemetry pipeline

Two different paths feed the stores:

- **Push (application telemetry).** The backend never talks to Tempo, Prometheus
  or Loki directly. It pushes all three signals with OTLP to the OpenTelemetry
  Collector, which routes each one to the right store.
- **Pull (server and cluster metrics).** Prometheus scrapes `/metrics` endpoints
  itself (node-exporter, kube-state-metrics, kubelet and cAdvisor). These targets
  are an optional bonus and are not part of the Collector pipeline.

Grafana queries the three stores.

![Telemetry pipeline with ports](docs/diagrams/telemetry-pipeline.svg)

Correlations configured in Grafana:

- logs to traces and traces to logs, through the `trace_id` written in every log line;
- metrics to traces, through exemplars stored by Prometheus.

### 3. What happens on one Run click

All steps inside the backend are spans of a single trace, so Tempo shows one
Run click as one tree.

![Request flow for one Run click](docs/diagrams/run-flow.svg)

### Ports

| Component | Port | Purpose | Exposed outside the cluster |
|---|---|---|---|
| Traefik | 80, 443 | Entry point for all hostnames | Yes, through the VM |
| OTel Collector | 4317, 4318 | OTLP gRPC and HTTP in | No |
| Tempo | 4317, 3200 | OTLP in, query API | No |
| Prometheus | 80 (service), 9090 (pod) | Remote write in, query API | No |
| Loki | 3100 | OTLP in, query API | No |
| Grafana | 80 (service), 3000 (pod) | Web UI | Yes, `grafana.lgtm.local` |
| IPFS (Kubo) | 5001 | API, used by the backend only | No |
| IPFS (Kubo) | 8080 | HTTP gateway | Yes, `ipfs.lgtm.local` |
| IPFS (Kubo) | 4001 | Swarm (peers) | Needs inbound reachability |

### Technical choices

| Choice | Instead of | Why |
|---|---|---|
| kind | minikube, k3d | Upstream Kubernetes in Docker, simple config, fast to recreate on a fresh VM |
| Traefik | ingress-nginx | ingress-nginx is retired and no longer receives security fixes; Traefik installs with one Helm chart and uses the standard Ingress API |
| Prometheus | Mimir | Same features we need (remote write, exemplars) with far less memory on a single VM |
| Tempo | Jaeger | Same Grafana family, best fit for trace to log correlation |
| OTel Collector | direct export from the app | One address for the app, and routing or processing can change without touching the code |
| Helm with pinned chart versions | raw manifests, latest charts | Less YAML to maintain, and a fresh VM installs exactly what was tested |

## Resources

- OpenTelemetry docs: https://opentelemetry.io/docs/
- Grafana, Loki, Tempo, Mimir docs: https://grafana.com/docs/
- Prometheus docs: https://prometheus.io/docs/
- IPFS docs: https://docs.ipfs.tech/
- WASI / Wasmtime docs: https://wasmtime.dev/
- Kubernetes docs: https://kubernetes.io/docs/
