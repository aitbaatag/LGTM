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

TODO: diagram + explanation of each component and technical choices.

## Resources

- OpenTelemetry docs: https://opentelemetry.io/docs/
- Grafana, Loki, Tempo, Mimir docs: https://grafana.com/docs/
- Prometheus docs: https://prometheus.io/docs/
- IPFS docs: https://docs.ipfs.tech/
- WASI / Wasmtime docs: https://wasmtime.dev/
- Kubernetes docs: https://kubernetes.io/docs/

### Use of AI

TODO: describe for which tasks and which parts of the project AI was used
(e.g. generated the repo scaffolding script, reviewed by both of us).
