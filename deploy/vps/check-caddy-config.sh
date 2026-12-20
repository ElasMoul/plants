#!/usr/bin/env bash
# Validates the FULL Caddy config (Caddyfile + every site file mounted from the
# shared sites folder) in a throwaway container, before the running stack is touched.
#
# Usage: check-caddy-config.sh <caddy-image> <Caddyfile> <sites-dir>
# Environment: API_DOMAIN (required) and API_DOMAIN_ALIAS (optional), as the caddy
# service in docker-compose.yml receives them.
#
# Shared by .github/workflows/deploy.yml (real /opt/edge/sites) and
# deploy/vps/test-caddy-config.sh (temp folders), so the guard that is tested is
# the guard that ships.
set -euo pipefail

if [ "$#" -ne 3 ]; then
  echo "usage: $0 <caddy-image> <Caddyfile> <sites-dir>" >&2
  exit 2
fi

image=$1
# Git Bash on Windows (local runs only): hand docker C:/... host paths and keep
# the /etc/caddy/... container paths untouched. A no-op on the Linux runner and VPS.
export MSYS_NO_PATHCONV=1
hostpath() { if command -v cygpath >/dev/null 2>&1; then cygpath -m "$1"; else realpath "$1"; fi; }
caddyfile=$(hostpath "$2")
sites=$(hostpath "$3")

: "${API_DOMAIN:?API_DOMAIN must be set, as in /opt/plantpal/.env}"
[ -f "$caddyfile" ] || { echo "Caddyfile not found: $caddyfile" >&2; exit 2; }
[ -d "$sites" ] || { echo "sites folder not found: $sites" >&2; exit 2; }

if ! docker run --rm --pull=missing \
  -e API_DOMAIN="$API_DOMAIN" \
  -e API_DOMAIN_ALIAS="${API_DOMAIN_ALIAS:-}" \
  -v "$caddyfile:/etc/caddy/Caddyfile:ro" \
  -v "$sites:/etc/caddy/sites:ro" \
  "$image" caddy validate --config /etc/caddy/Caddyfile </dev/null; then
  echo "Caddy config is invalid. A site file in /opt/edge/sites is the likely cause" \
    "(one site block per file, no global options); fix or remove it, then deploy again." >&2
  exit 1
fi
