# Application manifests

Deployments, Services and Ingress for the frontend and backend.
Remember: resource requests/limits and a restrictive securityContext.
EO

write_file k8s/ipfs/README.md <<'EOF'
# IPFS

Kubo node + gateway. Think about persistence (PVC) and how port 4001 is
reachable from outside (NAT limitations must be explained at evaluation).
