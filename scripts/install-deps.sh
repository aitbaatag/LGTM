#!/usr/bin/env bash
# Installs the tools required by the Makefile.
# Supports: Debian/Ubuntu Linux (the evaluation VM) and macOS (Homebrew).
# Idempotent: tools that are already installed are skipped.
set -euo pipefail

KIND_VERSION="${KIND_VERSION:-v0.27.0}"
OS="$(uname -s)"

case "$(uname -m)" in
x86_64) ARCH=amd64 ;;
aarch64 | arm64) ARCH=arm64 ;;
*)
  echo "Unsupported architecture: $(uname -m)"
  exit 1
  ;;
esac

have() { command -v "$1" >/dev/null 2>&1; }

install_linux() {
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
}

install_macos() {
  if ! have brew; then
    echo "Homebrew is required: https://brew.sh"
    exit 1
  fi

  echo ">> make and git (Xcode Command Line Tools)"
  if ! have make || ! have git; then
    xcode-select --install || true
    echo "Finish the Xcode tools installation, then re-run this script."
    exit 1
  fi

  echo ">> kubectl, kind, helm (Homebrew)"
  for pkg in kubectl kind helm; do
    brew list "$pkg" >/dev/null 2>&1 || brew install "$pkg"
  done

  echo ">> Docker"
  if ! have docker; then
    echo "Docker not found. Install Docker Desktop (or OrbStack / Colima), start it, then re-run."
    exit 1
  fi
  if ! docker info >/dev/null 2>&1; then
    echo "Docker is installed but not running. Start it and re-run."
    exit 1
  fi
}

case "$OS" in
Linux) install_linux ;;
Darwin) install_macos ;;
*)
  echo "Unsupported OS: $OS"
  exit 1
  ;;
esac

echo
echo "Installed versions:"
docker --version
kubectl version --client
kind --version
helm version --short
