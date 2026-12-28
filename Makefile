# =============================================================================
# LGTM - Makefile
# =============================================================================
CLUSTER_NAME ?= lgtm
KIND_CONFIG  := k8s/cluster/kind-config.yaml
NAMESPACE    := lgtm
HOSTS_LINE   := 127.0.0.1 lgtm.local grafana.lgtm.local ipfs.lgtm.local

.DEFAULT_GOAL := help
.PHONY: help all install cluster ingress build deploy observability app ipfs \
        hosts status logs clean re grafana grafana-password grafana grafana-password

help: ## Show this help
	@grep -E '^[a-zA-Z_-]+:.*?## ' $(MAKEFILE_LIST) | \
		awk 'BEGIN {FS = ":.*?## "}; {printf "  \033[36m%-15s\033[0m %s\n", $$1, $$2}'

all: install deploy hosts ## Install, deploy and configure hosts

install: ## Install required packages (docker, kubectl, kind, helm...)
	@bash scripts/install-deps.sh

cluster: ## Create the local Kubernetes cluster
	@kind get clusters | grep -qx $(CLUSTER_NAME) || \
		kind create cluster --name $(CLUSTER_NAME) --config $(KIND_CONFIG)
	@kubectl apply -f k8s/cluster/namespace.yaml

ingress: ## Install the Traefik ingress controller
	@helm repo add traefik https://traefik.github.io/charts >/dev/null 2>&1 || true
	@helm repo update traefik
	@helm upgrade --install traefik traefik/traefik \
		--namespace traefik --create-namespace \
		--values k8s/ingress/traefik-values.yaml --wait --timeout 3m

build: ## Build application images and load them into the cluster
	@docker build -t lgtm-backend:dev --target api backend/
	@docker build -t lgtm-worker:dev --target worker backend/
	@docker build -t lgtm-frontend:dev frontend/
	@kind load docker-image lgtm-backend:dev lgtm-worker:dev lgtm-frontend:dev --name $(CLUSTER_NAME)

observability: ## Deploy OTel Collector and the storage backends
	@helm repo add grafana-community https://grafana-community.github.io/helm-charts >/dev/null 2>&1 || true
	@helm repo add prometheus-community https://prometheus-community.github.io/helm-charts >/dev/null 2>&1 || true
	@helm repo add open-telemetry https://open-telemetry.github.io/opentelemetry-helm-charts >/dev/null 2>&1 || true
	@helm repo update grafana-community prometheus-community open-telemetry
	@helm upgrade --install prometheus prometheus-community/prometheus --version 31.3.1 \
		--namespace $(NAMESPACE) --create-namespace \
		--values k8s/observability/prometheus/values.yaml --wait --timeout 5m
	@helm upgrade --install tempo grafana-community/tempo --version 3.2.2 \
		--namespace $(NAMESPACE) --create-namespace \
		--values k8s/observability/tempo/values.yaml --wait --timeout 5m
	@helm upgrade --install loki grafana-community/loki --version 22.6.0 \
		--namespace $(NAMESPACE) --create-namespace \
		--values k8s/observability/loki/values.yaml --wait --timeout 5m
	@helm upgrade --install otel-collector open-telemetry/opentelemetry-collector --version 0.185.0 \
		--namespace $(NAMESPACE) --create-namespace \
		--values k8s/observability/otel-collector/values.yaml --wait --timeout 3m

grafana: ## Deploy Grafana with provisioned datasources and dashboards
	@kubectl -n $(NAMESPACE) get secret grafana-admin >/dev/null 2>&1 || \
		kubectl -n $(NAMESPACE) create secret generic grafana-admin \
			--from-literal=admin-user=admin \
			--from-literal=admin-password="$$(head -c 18 /dev/urandom | base64)"
	@kubectl -n $(NAMESPACE) create configmap lgtm-dashboards --from-file=dashboards/ \
		--dry-run=client -o yaml | kubectl apply -f -
	@helm upgrade --install grafana grafana-community/grafana --version 15.5.0 \
		--namespace $(NAMESPACE) --create-namespace \
		--values k8s/observability/grafana/values.yaml --wait --timeout 5m

grafana-password: ## Print the Grafana admin password
	@kubectl -n $(NAMESPACE) get secret grafana-admin -o jsonpath='{.data.admin-password}' | base64 -d; echo

ipfs: ## Deploy the IPFS node and gateway
	@kubectl apply -f k8s/ipfs/
	@kubectl -n $(NAMESPACE) rollout status statefulset/ipfs --timeout=180s

app: ## Deploy backend and frontend
	@kubectl apply -f k8s/app/
	@kubectl -n $(NAMESPACE) rollout restart deployment/backend deployment/frontend
	@kubectl -n $(NAMESPACE) rollout status deployment/backend --timeout=240s
	@kubectl -n $(NAMESPACE) rollout status deployment/frontend --timeout=180s

deploy: cluster ingress build observability grafana ipfs app ## Deploy the whole infrastructure

hosts: ## Add lgtm.local hostnames to /etc/hosts
	@grep -q "lgtm.local" /etc/hosts || echo "$(HOSTS_LINE)" | sudo tee -a /etc/hosts

status: ## Show pods and ingresses
	@kubectl get pods,svc,ingress -A

logs: ## Tail backend logs
	@kubectl -n $(NAMESPACE) logs -l app=backend -c api -f --tail=100

clean: ## Delete the cluster
	@kind delete cluster --name $(CLUSTER_NAME)

re: clean deploy ## Rebuild everything from scratch
