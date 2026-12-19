#!/usr/bin/env bash
set -euo pipefail

timeout_seconds=${SMOKE_TIMEOUT_SECONDS:-180}
if [[ ! $timeout_seconds =~ ^[1-9][0-9]*$ ]]; then
  echo 'SMOKE_TIMEOUT_SECONDS debe ser un entero positivo' >&2
  exit 2
fi
api_url=${SMOKE_API_URL:-http://127.0.0.1:8080}
realtime_url=${SMOKE_REALTIME_URL:-http://127.0.0.1:8081}
deadline=$((SECONDS + timeout_seconds))
diagnostics=$(mktemp -d)
trap 'rm -rf "$diagnostics"' EXIT

wait_ready() {
  local url=$1 status=000 remaining request_timeout
  echo "Esperando readiness: $url"
  while (( SECONDS < deadline )); do
    remaining=$((deadline - SECONDS))
    request_timeout=$((remaining < 5 ? remaining : 5))
    if status=$(curl --silent --show-error --connect-timeout 2 --max-time "$request_timeout" \
      --output "$diagnostics/body" --write-out '%{http_code}' "$url" 2>"$diagnostics/error"); then
      if [[ $status == 200 ]]; then
        echo "Readiness verificado: $url"
        return 0
      fi
    fi
    if (( SECONDS < deadline )); then sleep 1; fi
  done
  echo "Readiness no disponible tras ${timeout_seconds}s: $url (HTTP $status)" >&2
  if [[ -f $diagnostics/body ]]; then cat "$diagnostics/body" >&2; fi
  if [[ -s $diagnostics/error ]]; then cat "$diagnostics/error" >&2; fi
  return 1
}

wait_ready "$api_url/q/health/ready"
wait_ready "$realtime_url/q/health/ready"
for base in "$api_url" "$realtime_url"; do
  for path in /q/openapi /q/swagger-ui/; do
    curl --fail --silent --show-error --connect-timeout 2 --max-time 10 --output /dev/null "$base$path"
    echo "Verificado: $base$path"
  done
done
