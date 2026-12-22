# LGTM setup: a guided explanation

This guide explains what the current repository configures, why the main
settings are there, and how the parts connect. It describes the files as they
exist now; a few application and dashboard pieces are still placeholders.

## 1. The big picture

This repository is intended to run a local Kubernetes cluster inside one VM.
The cluster is created by **kind**, which runs Kubernetes nodes as Docker
containers. **Traefik** accepts browser traffic, and Helm installs the
observability services:

- **OpenTelemetry Collector** receives telemetry from an application.
- **Tempo** stores traces.
- **Prometheus** stores metrics.
- **Loki** stores logs.
- **Grafana** queries those stores and displays dashboards.

The intended application is a code playground: a frontend sends code to a
backend, which would compile and run it and share its output through IPFS. The
current application Dockerfiles and deployment targets are TODOs, so this is
the intended design rather than a fully deployed application.

## 2. How browser traffic gets into the cluster

The two files to read together are
[`k8s/cluster/kind-config.yaml`](../k8s/cluster/kind-config.yaml) and
[`k8s/ingress/traefik-values.yaml`](../k8s/ingress/traefik-values.yaml).
There are two port-forwarding steps; they are related but not the same.

### Step A: the host computer forwards ports into the kind node

In `kind-config.yaml`:

- `kind: Cluster` says this file describes a kind cluster.
- `apiVersion: kind.x-k8s.io/v1alpha4` selects kind's cluster-config format.
- `nodes:` lists the Kubernetes nodes kind should create.
- `role: control-plane` creates the control-plane node. This one-node setup
  uses it to run both Kubernetes control-plane components and workloads.
- `kubeadmConfigPatches:` lets the config add a setting to the node's
  Kubernetes bootstrap configuration.
- `nodeRegistration.kubeletExtraArgs.node-labels` puts the label
  `ingress-ready=true` on this node. Traefik uses that label to choose where
  it runs.
- `extraPortMappings:` asks kind to publish ports between the host and the
  node container.
- `containerPort: 80` and `hostPort: 80` mean traffic arriving at port 80 on
  the VM is forwarded to port 80 on the kind node. The same mapping is made
  for port 443. `protocol: TCP` says these are TCP connections.

So the first hop is:

```text
VM port 80 or 443 -> kind node-container port 80 or 443
```

This is what lets a browser on the VM (or a machine that can reach the VM)
connect to the cluster through ordinary web ports.

### Step B: Traefik receives traffic on the node

In `traefik-values.yaml`:

- `ports.web.port: 8000` is Traefik's internal HTTP entrypoint port.
- `ports.web.hostPort: 80` asks the Traefik pod to bind port 80 on the
  Kubernetes node. This is the port the first mapping forwards traffic to.
- `ports.websecure.port: 8443` and `hostPort: 443` do the equivalent for
  Traefik's HTTPS entrypoint.
- `service.spec.type: ClusterIP` means Traefik's Kubernetes Service is
  internal to the cluster; external entry traffic comes through the node's
  host ports instead of a separate LoadBalancer service.
- `ingressClass.enabled: true` enables Traefik's IngressClass.
- `isDefaultClass: true` makes it the default class for Ingress resources that
  do not name a class.
- `nodeSelector.ingress-ready: "true"` schedules Traefik only on the node
  labeled in the kind config.
- The `tolerations` entry allows Traefik to run on a control-plane node even
  though Kubernetes normally reserves such nodes for control-plane work.

The full HTTP path is therefore:

```text
browser -> VM port 80 -> kind node port 80 -> Traefik hostPort 80
        -> Traefik web entrypoint (8000) -> matching Ingress -> application Service
```

The same idea applies to port 443 and Traefik's secure entrypoint. The current
Grafana `root_url` is configured as HTTP, so do not assume the setup has
configured HTTPS certificates just because port 443 is mapped.

The Ingress README describes the intended hostname rules:
`lgtm.local` for the web app, `grafana.lgtm.local` for Grafana, and
`ipfs.lgtm.local` for the IPFS gateway. The Grafana rule is configured in its
values file, and the IPFS gateway rule is in `k8s/ipfs/ipfs.yaml`. The
application routes are not yet implemented as Kubernetes manifests.

## 3. Makefile: the operator's command menu

[`Makefile`](../Makefile) collects the commands used to install and deploy the
setup.

### Shared variables

- `CLUSTER_NAME ?= lgtm` sets the default cluster name, while still allowing
  the caller to override it.
- `KIND_CONFIG := ...`, `NAMESPACE := lgtm`, and `HOSTS_LINE := ...` save
  values reused by targets. `HOSTS_LINE` lists the local hostnames that
  `make hosts` adds to `/etc/hosts`.
- `.DEFAULT_GOAL := help` makes plain `make` display the help target.
- `.PHONY` marks names as commands rather than files. For example, an
  accidental file named `cluster` should not prevent `make cluster` from
  running.

### What each target does

- `help` extracts targets with `##` descriptions and prints them.
- `all` runs `install`, `deploy`, and `hosts`.
- `install` runs `scripts/install-deps.sh`.
- `cluster` checks whether the named kind cluster exists. If it does not, it
  creates it using `kind-config.yaml`. It then applies
  `k8s/cluster/namespace.yaml`.
- `ingress` adds and updates the Traefik Helm repository, then installs or
  upgrades the `traefik` release using the values file. `--namespace traefik`
  keeps Traefik in its own namespace; `--create-namespace` creates that
  namespace if necessary. `--wait` waits for resources to become ready, and
  `--timeout 3m` limits the wait.
- `build` currently only prints a TODO. It does **not** build or load the
  backend or frontend images yet.
- `observability` adds the Helm repositories and installs or upgrades
  Prometheus, Tempo, Loki, and the OpenTelemetry Collector in namespace
  `lgtm`. Each `--version` pins a chart version, so Helm does not silently
  select a newer chart on the next deployment. These are chart versions, not
  necessarily the application image versions.
- `grafana` creates the admin Secret if it does not already exist. Its
  password is generated randomly and is not placed in the values file. It
  creates or updates a ConfigMap from `dashboards/`, then installs or upgrades
  Grafana with its values file.
- `grafana-password` reads and decodes the admin password from that Secret.
- `ipfs` applies the manifests in `k8s/ipfs/` and waits for the IPFS
  StatefulSet rollout. `app` currently prints a TODO message and does not
  deploy the frontend or backend.
- `deploy` lists the intended deployment order: cluster, ingress, build,
  observability, Grafana, IPFS, and app. Because `build` and `app` are TODOs,
  `make deploy` does not yet produce the complete application described in
  the README.
- `hosts` adds the hostname line to `/etc/hosts` if it does not find
  `lgtm.local` there. It uses `sudo` because that file is system-owned.
- `status` lists pods, Services, and Ingresses across all namespaces.
- `logs` follows logs from pods labeled `app=backend`; it will only be useful
  once a backend deployment with that label exists.
- `clean` deletes the kind cluster.
- `re` runs `clean` and then `deploy`, recreating the cluster and its
  deployments. It does not install dependencies or add host entries.

`helm upgrade --install NAME CHART` is useful for repeatable deployment:
the first run installs a release; later runs upgrade that same release with
the supplied values. It avoids having to choose separate install and update
commands. It does not mean every target is perfectly idempotent or that every
application is ready; for example, the TODO targets remain TODOs.

The `@` before a recipe command suppresses Make's echo of that command. The
`$$` in Make recipes represents a literal `$` to the shell; this is needed in
the generated-password command.

## 4. Dependency installer

[`scripts/install-deps.sh`](../scripts/install-deps.sh) installs tools needed
by the Makefile.

- `#!/usr/bin/env bash` runs the script using Bash found on the system.
- `set -euo pipefail` makes the script stop on a failing command, use of an
  unset variable, or a failed command inside a pipeline.
- `KIND_VERSION="${KIND_VERSION:-v0.27.0}"` uses an environment-provided
  version if set, otherwise defaults kind to `v0.27.0`.
- `OS="$(uname -s)"` detects Linux versus macOS.
- The architecture `case` converts common machine names to download names
  (`amd64` or `arm64`) and stops for unsupported architectures.
- `have()` uses `command -v` to check if a command is available on `PATH`.
  This avoids reinstalling tools that are already available.

On Linux, `install_linux` installs basic packages, installs Docker only if
needed, enables the Docker service, and adds the current user to the Docker
group if necessary. Group membership normally takes effect after logging out
and back in (or starting a new group shell). It downloads `kubectl` if
missing, using Kubernetes' current stable version, installs the configured
kind version if missing, and installs Helm if missing.

On macOS, `install_macos` requires Homebrew, checks for Xcode command-line
tools (`make` and `git`), installs `kubectl`, `kind`, and `helm` through
Homebrew if needed, and checks that Docker is installed and running.

At the end, the script prints tool versions. Note that kind has an explicit
default version here; `kubectl` and Helm are not pinned to exact versions by
this script.

## 5. Namespace

[`namespace.yaml`](../k8s/cluster/namespace.yaml) defines a Kubernetes
Namespace named `lgtm`.

- `apiVersion: v1` is the core Kubernetes API version for a Namespace.
- `kind: Namespace` identifies the resource type.
- `metadata.name: lgtm` gives the namespace its name.

Namespaces group resources and allow short service names such as `tempo` to
resolve within the same namespace. The observability releases and Grafana are
installed into `lgtm`.

## 6. OpenTelemetry data flow

[`otel-collector/values.yaml`](../k8s/observability/otel-collector/values.yaml)
configures the Collector. Applications send telemetry to the Collector rather
than needing separate Prometheus, Loki, and Tempo endpoints in their code.

- `mode: deployment` runs the Collector as a Kubernetes Deployment.
- `image.repository` selects the contrib Collector image, which includes
  additional receivers and exporters.
- `fullnameOverride: otel-collector` fixes the generated release/resource
  name so the service is addressable as `otel-collector`.
- `config.exporters` describes where outgoing telemetry is sent:
  - `debug` prints telemetry details, useful while troubleshooting.
  - `otlp_grpc/tempo` sends OTLP traces to `tempo:4317`. `tls.insecure: true`
    disables TLS for this in-cluster connection.
  - `prometheusremotewrite` sends metrics to
    `http://prometheus-server:80/api/v1/write`.
  - `otlp_http/loki` sends logs to `http://loki:3100/otlp`.
- `config.service.pipelines` connects receivers, processors, and exporters
  for each signal:
  - `traces` receives OTLP, runs `memory_limiter` and `batch`, then exports to
    Tempo and debug.
  - `metrics` receives OTLP, applies the same processors, then exports to
    Prometheus and debug.
  - `logs` receives OTLP, applies the same processors, then exports to Loki
    and debug.
- `memory_limiter` helps limit Collector memory use. `batch` groups telemetry
  before exporting, which can improve efficiency.

The values file references the `otlp` receiver and those processors by name.
Helm renders the chart values into the Collector's actual configuration; use
the generated ConfigMap to see the final configuration that the pod receives.
The backend README specifies the intended endpoint as
`otel-collector.lgtm.svc:4317` (OTLP gRPC). Since the app is intended to share
the `lgtm` namespace, `otel-collector:4317` is the shorter equivalent.

This application-to-Collector path is a **push** path: the app sends its
telemetry. Prometheus scraping other Kubernetes components would be a
separate **pull** path, but the current Prometheus values disable the
node-exporter and kube-state-metrics subcharts.

## 7. The storage backends

### Prometheus

[`prometheus/values.yaml`](../k8s/observability/prometheus/values.yaml)
disables Alertmanager, kube-state-metrics, node-exporter, and pushgateway to
keep this local setup smaller. It configures the Prometheus server with:

- `web.enable-lifecycle`: enables the lifecycle HTTP endpoint.
- `web.enable-remote-write-receiver`: allows the Collector's
  Prometheus-remote-write exporter to send metrics to Prometheus.
- `enable-feature=exemplar-storage`: enables exemplar storage, which lets a
  metric sample carry a trace ID for a Grafana metric-to-trace link.

The chart's server Service is named `prometheus-server`, matching the
Collector endpoint.

### Tempo

[`tempo/values.yaml`](../k8s/observability/tempo/values.yaml) sets
`fullnameOverride: tempo`, which gives the service the stable name used by
the Collector and Grafana. Persistence is enabled with a 5 GiB volume so
traces can survive a pod restart, assuming the local Kubernetes storage
provisioner supplies the volume.

### Loki

[`loki/values.yaml`](../k8s/observability/loki/values.yaml) sets
`fullnameOverride: loki` for the stable service name.

- `deploymentMode: Monolithic` and `singleBinary.replicas: 1` select one Loki
  process rather than a distributed deployment.
- `loki.auth_enabled: false` disables Loki authentication, appropriate only
  for this local/trusted lab setup.
- `replication_factor: 1` is consistent with a single replica.
- `storage.type: filesystem` uses local filesystem storage.
- `schemaConfig` specifies the index/storage schema and its start date.
- `singleBinary.persistence` requests a 5 GiB persistent volume.
- The gateway, caches, canary, and chart test are disabled to reduce resource
  use. The backend/read/write scalable components are set to zero because
  single-binary mode is used.

## 8. Grafana: datasources, correlations, dashboards

[`grafana/values.yaml`](../k8s/observability/grafana/values.yaml) configures
Grafana itself.

- `fullnameOverride: grafana` fixes its release resource name.
- `admin.existingSecret` tells the chart to get admin credentials from the
  Secret created by the Makefile. `userKey` and `passwordKey` name the keys
  within that Secret.
- `persistence` requests a 1 GiB volume for Grafana data.
- `ingress` enables an Ingress handled by Traefik for
  `grafana.lgtm.local` at `/`.
- `grafana.ini.server` sets Grafana's domain and external root URL.
- `analytics` turns off usage reporting and update checks.

`datasources` provisions the three data sources automatically:

- **Prometheus** uses `http://prometheus-server:80` and is the default source.
  Its `exemplarTraceIdDestinations` maps the metric label `trace_id` to the
  Tempo datasource, enabling metric-to-trace navigation.
- **Tempo** uses `http://tempo:3200`. `tracesToLogsV2` connects a trace to Loki
  and searches a time window five minutes either side of the span. Its query
  filters logs with the trace's ID.
- **Loki** uses `http://loki:3100`. Its `derivedFields` extracts `trace_id`
  from a log and links that value to the Tempo datasource.
- The `$$` before Grafana template variables is intentional: it preserves
  the `$` expression for Grafana to interpret in the query rather than
  treating it as a variable while configuration is processed.

`dashboardProviders` tells Grafana to load file-based dashboards from
`/var/lib/grafana/dashboards/lgtm`. `dashboardsConfigMaps` mounts the
`lgtm-dashboards` ConfigMap there. The Makefile builds that ConfigMap from the
JSON files in `dashboards/`.

The current dashboard JSON files define titles and metadata but have
`"panels": []`; they do not yet contain visualizations.

## 9. Application files and current TODOs

- `backend/README.md` describes the intended API: compile submitted code to
  WebAssembly, run it with WASI sandbox limits, upload code/output to IPFS,
  and emit traces, metrics, and logs. It names spans and metrics that the
  backend should eventually produce.
- `frontend/README.md` describes the intended playground UI.
- `backend/Dockerfile` and `frontend/Dockerfile` each currently contain only
  a TODO, so there are no buildable application images defined there yet.
- `k8s/app/README.md` describes planned frontend/backend Deployments,
  Services, and Ingress, but there are no application manifest files in that
  directory.
- `k8s/ipfs/ipfs.yaml` deploys a single Kubo node as a StatefulSet with a
  persistent volume claim. Its Service exposes the API to other cluster
  workloads and its gateway through the `ipfs.lgtm.local` Ingress. The API
  port is not routed through the Ingress.
- In that manifest, `serviceName: ipfs` associates the StatefulSet with the
  headless `ipfs` Service (`clusterIP: None`), which gives its pod a stable
  network identity. The Service's named ports route to the container's
  `swarm` (4001), `api` (5001), and `gateway` (8080) ports. The backend should
  use `http://ipfs:5001`; only the gateway port is included in the Ingress.
- The StatefulSet runs one `ipfs/kubo:v0.43.0` container. `IPFS_PROFILE:
  server` selects Kubo's server profile on initialization. Readiness and
  liveness TCP probes check whether its API port is accepting connections;
  they do not verify that every IPFS operation succeeds. Resource requests
  reserve CPU/memory, and the memory limit caps the container.
- `volumeClaimTemplates` creates a 5 GiB `ReadWriteOnce` claim for the pod,
  mounted at Kubo's data directory `/data/ipfs`. Kubernetes keeps that claim
  when the pod is replaced, which is why the added content remains after a
  pod restart.
- The gateway Ingress matches `ipfs.lgtm.local` and forwards HTTP requests to
  Service port 8080. The API port 5001 is cluster-internal; exposing it through
  the public Ingress would unnecessarily expose Kubo's administrative API.
- The Makefile's `build` and `app` targets are still TODOs, so the frontend
  and backend are not deployed yet.
- `.gitignore` excludes local editor files, secrets, build output, and
  generated Helm/Kubernetes artifacts. For example, `.env`, private keys,
  `node_modules/`, and `*.wasm` should not be committed.
- `docs/diagrams/` contains SVG and PNG architecture diagrams that illustrate
  the network, telemetry, and run flows.

## 10. Useful commands for checking the deployed result

Run these after deploying the parts that are implemented:

```bash
helm list -A
helm get values otel-collector -n lgtm
kubectl -n lgtm get pods,svc,ingress,pvc
kubectl -n lgtm get configmap otel-collector -o yaml
kubectl -n lgtm get pods
```

- `helm list -A` lists Helm releases across namespaces.
- `helm get values` shows values explicitly supplied for a release; it may
  not show every chart default.
- `kubectl get pods,svc,ingress,pvc` shows workload status, internal service
  addresses, ingress rules, and persistent-volume claims.
- The Collector ConfigMap shows the generated configuration, which may
  contain chart defaults in addition to this repository's values.
- To inspect a Prometheus pod, first get its actual name from `kubectl get
  pods`, then run:

```bash
kubectl -n lgtm describe pod <actual-prometheus-pod-name>
```

The angle-bracketed value is a placeholder, not a literal pod name.

## 11. Short answers to evaluation questions

**What is the path for `grafana.lgtm.local`?**  
The hostname resolves through `/etc/hosts` to the VM; VM port 80 is mapped by
kind to node port 80; Traefik binds that node port and matches the Grafana
Ingress hostname; the Ingress sends the request to Grafana's Service and pod.

**Why does the backend only need the Collector address?**  
The backend pushes OTLP to the Collector, and the Collector routes traces,
metrics, and logs to their separate backends. This centralizes routing
configuration.

**What is the difference between a chart, release, and values?**  
A chart is the packaged Kubernetes application definition; a release is one
installed instance of that chart; values configure that instance.

**Why does Prometheus need the remote-write and exemplar flags?**  
The remote-write receiver accepts metrics from the Collector. Exemplar
storage preserves trace IDs associated with metric samples so Grafana can
link a metric observation to a trace.

**What breaks if the Loki or Tempo Service name changes?**  
Any URL pointing to the old DNS name fails to resolve or reaches the wrong
service. Update the Collector exporter endpoints and Grafana datasource URLs
when changing those names.
