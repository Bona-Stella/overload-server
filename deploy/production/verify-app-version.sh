#!/usr/bin/env bash
# Run before replacing the containers. Clients refuse every update while the server's
# OVERLOAD_APP_LATEST_VERSION differs from the release.json of the PWA image served with it.
# Usage: bash verify-app-version.sh [docker compose options], for example
#   bash verify-app-version.sh --env-file compose.env -f compose.yaml
set -euo pipefail

fail() { printf 'Version check failed: %s\n' "$1" >&2; exit 1; }

# The resolved model already merges env_file with environment, so these are the values that would run.
# It can hold connection settings; read the two values and never print the rest.
config=$(docker compose "$@" config) || fail 'the Compose configuration is not valid'
setting() {
  awk -v service="$1" -v indent="$2" -v key="$3" '
    /^[^ ]/ { services = $0 == "services:"; current = "" }
    services && /^  [^ ]/ { current = $1 }
    current == service ":" && index($0, indent key ":") == 1 { gsub(/"/, "", $2); print $2; exit }
  ' <<< "$config"
}
server=$(setting backend '      ' OVERLOAD_APP_LATEST_VERSION)
image=$(setting frontend '    ' image)
[[ -n "$server" ]] || fail 'the backend service has no OVERLOAD_APP_LATEST_VERSION'
[[ -n "$image" ]] || fail 'the frontend service has no image'

container=$(docker create "$image") || fail "cannot open the frontend image $image"
trap 'docker rm "$container" >/dev/null' EXIT
release=$(docker cp "$container:/srv/pwa/release.json" - | tar -xO) || fail 'the frontend image has no release.json'
[[ "$release" =~ \"version\":\"([0-9]+\.[0-9]+\.[0-9]+)\" ]] || fail 'release.json has no version'
pwa=${BASH_REMATCH[1]}

[[ "$server" == "$pwa" ]] ||
  fail "OVERLOAD_APP_LATEST_VERSION is $server but the PWA image is $pwa. Set both to the same release before deploying."
printf 'Server and PWA versions match: %s\n' "$pwa"
