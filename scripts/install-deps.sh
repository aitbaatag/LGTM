#!/usr/bin/env bash
# Installs the tools required by the Makefile on a fresh Debian/Ubuntu VM
set -euo pipefail

KIND_VERSION="${KIND_VERSION:-v0.27.0}"

case "$(uname -m)" in
	x86_64)        ARCH=amd64 ;;
	aarch64|arm64) ARCH=arm64 ;;
	*) echo "Unsupported architecture: $(uname -m)"; exit 1 ;;
esac

have() { command -v "$1" >/dev/null 2>&1; }

echo ">> Base packages"
sudo apt-get update -y
sudo apt-get install -y curl ca-certificates make git

echo ">> Docker"
if ! have docker; then
	sudo apt-get install -y docker.io
fi
sudo systemctl enable --now docker
if ! id -nG "$(id -un)" | grep -qw docker; then
	sudo usermod -aG docker "$(id -un)"
	echo "NOTE: added you to the docker group. Log out and back in (or run 'newgrp docker')."
fi

echo ">> kubectl"
if ! have kubectl; then
	KVER="$(curl -fsSL https://dl.k8s.io/release/stable.txt)"
	curl -fsSLo /tmp/kubectl "https://dl.k8s.io/release/${KVER}/bin/linux/${ARCH}/kubectl"
	sudo install -m 0755 /tmp/kubectl /usr/local/bin/kubectl
fi

echo ">> kind ${KIND_VERSION}"
if ! have kind; then
	curl -fsSLo /tmp/kind "https://kind.sigs.k8s.io/dl/${KIND_VERSION}/kind-linux-${ARCH}"
	sudo install -m 0755 /tmp/kind /usr/local/bin/kind
fi

echo ">> helm"
if ! have helm; then
	curl -fsSL https://raw.githubusercontent.com/helm/helm/main/scripts/get-helm-3 | bash
fi

echo
echo "Installed versions:"
docker --version
kubectl version --client
kind --version
helm version --short
EOF
chmod +x scripts/install-deps.sh 
 