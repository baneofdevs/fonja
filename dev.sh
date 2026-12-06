#!/usr/bin/env bash
# Starts MySQL, the API, and the sibling frontend; Ctrl+C leaves MySQL running.
# Override the frontend location with FONJA_WEB_DIR.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
WEB_DIR="${FONJA_WEB_DIR:-$ROOT/../fonja-web}"

[[ -f "$ROOT/.env" ]] || { echo "Missing $ROOT/.env — cp .env.example .env and fill it in." >&2; exit 1; }
[[ -d "$WEB_DIR" ]] || { echo "Frontend not found at $WEB_DIR — set FONJA_WEB_DIR." >&2; exit 1; }

cd "$ROOT"

echo "==> Starting MySQL"
docker compose up -d --wait mysql

# Maven does not read .env on its own (see README).
set -a; . ./.env; set +a

if [[ ! -d "$WEB_DIR/node_modules" ]]; then
  echo "==> Installing frontend dependencies"
  (cd "$WEB_DIR" && npm install)
fi

pids=()
cleanup() {
  trap - INT TERM EXIT
  echo
  echo "==> Stopping API and frontend"
  for pid in "${pids[@]}"; do
    # Each service runs in its own process group, so this also reaches the JVM that mvnw forks.
    kill -TERM -- "-$pid" 2>/dev/null || true
  done
  wait 2>/dev/null || true
}
trap cleanup INT TERM EXIT

# Prefixes each line of a service's output so the two logs stay readable when interleaved.
run() {
  local name="$1" dir="$2"; shift 2
  setsid bash -c 'cd "$1"; shift; exec "$@"' _ "$dir" "$@" \
    > >(sed -u "s/^/[$name] /") 2>&1 &
  pids+=("$!")
}

echo "==> Starting API on http://localhost:8080 and frontend on http://localhost:5173"
run api "$ROOT" ./mvnw spring-boot:run
run web "$WEB_DIR" npm run dev

# Exit as soon as either service dies, taking the other down with it.
wait -n "${pids[@]}"
