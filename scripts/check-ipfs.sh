#!/bin/sh
# Compare both files via a fresh local peer or a public gateway with a locally pinned playground run.
set -eu
cd "$(dirname "$0")/.."
cid=${1:?Usage: sh scripts/check-ipfs.sh CID [--local-peer | https://gateway.example]}
gateway=${2:-https://ipfs.io}
case "$cid" in
    ''|*[!a-z2-7]*) echo 'Expected a base32 CID from the playground' >&2; exit 2 ;;
esac
case "$gateway" in
    --local-peer|https://*) ;;
    *) echo 'Use an HTTPS gateway' >&2; exit 2 ;;
esac
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
kubo() { docker compose -f compose.dev.yaml exec -T ipfs ipfs "$@"; }
kubo pin ls --type=recursive "$cid"
for file in main.rs output.txt; do
    kubo --offline cat "/ipfs/$cid/$file" > "$tmp/$file"
done
if [ "$gateway" = --local-peer ]; then
    # Reuse the running image, never its volume or its gateway.
    container=$(docker compose -f compose.dev.yaml ps -q ipfs)
    image=$(docker inspect -f '{{.Image}}' "$container")
    peer=$(kubo id -f='<id>')
    docker run --rm --network lgtm-dev_default --entrypoint sh \
        -e IPFS_PATH=/tmp/peer -e CID="$cid" -e PEER="$peer" "$image" -ec '
        ipfs init >/dev/null
        ipfs bootstrap rm --all >/dev/null
        ipfs config --json Discovery.MDNS.Enabled false
        ipfs daemon >/tmp/peer.log 2>&1 &
        pid=$!
        trap "kill $pid" EXIT
        for n in $(seq 1 20); do
            grep -q "Daemon is ready" /tmp/peer.log && break
            sleep 1
        done
        grep -q "Daemon is ready" /tmp/peer.log || exit 1
        ipfs --timeout=10s swarm connect "/dns4/ipfs/tcp/4001/p2p/$PEER" >&2
        for file in main.rs output.txt; do
            ipfs --timeout=30s cat "/ipfs/$CID/$file" > "$file"
            sha256sum "$file"
        done
    ' > "$tmp/received.sha256"
    (cd "$tmp" && shasum -a 256 -c received.sha256)
    echo 'Local peer verified both files. Public gateway access was not tested.'
    exit 0
fi
echo 'Both files available locally. Checking gateway...'
for file in main.rs output.txt; do
    url="${gateway%/}/ipfs/$cid/$file"
    curl -fsSL --proto '=https' --max-time 60 --max-filesize 131072 "$url" -o "$tmp/fetched"
    if ! cmp -s "$tmp/$file" "$tmp/fetched"; then
        echo "Unexpected response for $url (possibly an HTML gateway page)" >&2
        exit 1
    fi
    echo "Verified $url"
done
