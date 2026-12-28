#!/bin/sh
# Run via docker compose -f compose.dev.yaml run --rm -T --no-deps --entrypoint sh backend < backend/sandbox/check.sh
set -eu
work=$(mktemp -d)
other=$(mktemp -d)
trap 'rm -rf "$work" "$other"' EXIT
cd "$work"
export TMPDIR="$work"
compile() {
    "$LGTM_RUSTC_BIN" --target wasm32-wasip1 --edition 2021 -C opt-level=1 -C strip=symbols main.rs -o main.wasm
}
echo 'fn main() { println!("sandbox ready"); }' > main.rs
compile
test "$("$LGTM_WASMTIME_BIN" run -C cache=n -W timeout=5s main.wasm)" = 'sandbox ready'
# Use only a synthetic fixture. The same user can read it before restrictions apply.
echo fixture > "$other/fixture"
test -r "$other/fixture"
printf 'fn main() { println!("{}", include_str!("%s/fixture")); }\n' "$other" > main.rs
if compile 2>diagnostics; then echo 'Unexpected cross-run read' >&2; exit 1; fi
grep -q 'Permission denied' diagnostics
echo 'PASS: Rust to WASM, Wasmtime execution and cross-run read denial'
