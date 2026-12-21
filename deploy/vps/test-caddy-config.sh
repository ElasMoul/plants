#!/usr/bin/env bash
# Build-stage checks for the shared reverse proxy (PLA-174). Needs docker.
# Run from anywhere: deploy/vps/test-caddy-config.sh
set -euo pipefail
# Git Bash on Windows would rewrite the /etc/caddy/... container paths.
export MSYS_NO_PATHCONV=1

here=$(cd "$(dirname "$0")" && pwd)
image=$(sed -n 's/^ *image: *\(caddy:[^ ]*\) *$/\1/p' "$here/docker-compose.yml")
[ -n "$image" ] || { echo "caddy image not found in docker-compose.yml" >&2; exit 1; }
export API_DOMAIN=api.example.test API_DOMAIN_ALIAS=
tmp=$(mktemp -d)
if command -v cygpath >/dev/null 2>&1; then tmp=$(cygpath -m "$tmp"); fi
trap 'rm -rf "$tmp"' EXIT
fail=0

expect() { # <name> <expected exit> <command...>
  name=$1 want=$2
  shift 2
  set +e
  "$@" >"$tmp/out" 2>&1
  got=$?
  set -e
  if [ "$got" -eq "$want" ]; then
    echo "ok   $name (exit $got)"
  else
    echo "FAIL $name: exit $got, wanted $want"
    cat "$tmp/out"
    fail=1
  fi
}

mkdir "$tmp/empty" "$tmp/sample" "$tmp/broken" "$tmp/brace"
printf 'app.example.test {\n\trespond "ok"\n}\n' >"$tmp/sample/example.caddy"
printf 'app.example.test {\n\tnot_a_directive\n}\n' >"$tmp/broken/broken.caddy"
printf 'app.example.test {\n\trespond "ok"\n' >"$tmp/brace/unclosed.caddy"

expect "empty sites folder passes" 0 bash "$here/check-caddy-config.sh" "$image" "$here/Caddyfile" "$tmp/empty"
expect "one valid site file passes" 0 bash "$here/check-caddy-config.sh" "$image" "$here/Caddyfile" "$tmp/sample"
expect "unknown directive fails" 1 bash "$here/check-caddy-config.sh" "$image" "$here/Caddyfile" "$tmp/broken"
if grep -q '/opt/edge/sites' "$tmp/out"; then
  echo "ok   failure message names /opt/edge/sites"
else
  echo "FAIL failure message does not name /opt/edge/sites"
  fail=1
fi
expect "unclosed brace fails" 1 bash "$here/check-caddy-config.sh" "$image" "$here/Caddyfile" "$tmp/brace"

# Compose assertions: dummy values for the required variables.
export POSTGRES_PASSWORD=x REDIS_PASSWORD=x
# env_file: .env must exist for `config`; the server keeps the real one.
mkdir "$tmp/stack"
cp "$here/docker-compose.yml" "$here/Caddyfile" "$tmp/stack/"
: >"$tmp/stack/.env"
docker compose -f "$tmp/stack/docker-compose.yml" config --format json >"$tmp/compose.json"
python3 - "$tmp/compose.json" <<'PY' || fail=1
import json, sys
c = json.load(open(sys.argv[1]))
svc = c["services"]
ports = {n: s["ports"] for n, s in svc.items() if s.get("ports")}
assert list(ports) == ["caddy"], f"ports published by {list(ports)}"
assert {p["published"] for p in ports["caddy"]} == {"80", "443"}, ports["caddy"]
edge = [n for n, s in svc.items() if "edge" in s.get("networks", {})]
assert edge == ["caddy"], f"edge joined by {edge}"
assert "default" in svc["caddy"]["networks"], "caddy lost its default network"
assert c["networks"]["edge"]["external"] is True and c["networks"]["edge"]["name"] == "edge", c["networks"]
mounts = [(v["source"], v["target"], v.get("read_only")) for v in svc["caddy"]["volumes"]]
assert ("/opt/edge/sites", "/etc/caddy/sites", True) in mounts, mounts
# PLA-175: Caddy reaches the backend by a planotell- alias, never the shared-network-prone name.
be = svc["backend"]["networks"]
assert "edge" not in be, f"backend joined edge: {list(be)}"
assert "planotell-backend" in (be["default"] or {}).get("aliases", []), be
print("ok   compose: caddy-only ports and edge, edge external, sites read-only, backend off edge with planotell-backend alias")
PY
python3 -c '
import re, sys
ups = re.findall(r"^\s*reverse_proxy\s+(\S+)", sys.stdin.read(), re.M)
assert ups, "no reverse_proxy found"
assert all(u.startswith("planotell-") for u in ups), f"generic upstream in {ups}"
print("ok   Caddyfile: every reverse_proxy upstream is a planotell- alias", ups)
' <"$here/Caddyfile" || fail=1
exit "$fail"
