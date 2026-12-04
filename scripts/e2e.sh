#!/usr/bin/env bash
#
# Runs the web e2e specs on a stack of their own (ADR-0011, amended): a separate PostgreSQL, Mailpit and file store (the compose file of
# the repository under the project name bba-e2e, on other ports, loaded from db/migrations and db/seeds), the API on its own
# port and an `ng serve` of its own. The development stack (ports 54320, 10250, 18025, 19000, 8080, 4200) and its data are never used.
#
#   BBA_DEMO_PASSWORD=<db/seeds/README.md> scripts/e2e.sh                       every spec, then remove the stack
#   BBA_DEMO_PASSWORD=... scripts/e2e.sh -- e2e/journal.spec.ts                  arguments after -- go to Playwright
#   scripts/e2e.sh --keep                  leave the stack up afterwards (to look at a failure); the next run needs --replace
#   scripts/e2e.sh --replace               first remove a bba-e2e stack left by an earlier run (its data is deleted)
#
# Environment: BBA_DEMO_PASSWORD (required), BBA_GRADLE_ARGS and GRADLE_USER_HOME as in scripts/verify.sh (for example the
# -Dorg.gradle.java.installations.paths=... a machine needs to find JDK 21).
#
# Teardown removes only this project's containers and volumes (`down -v` on bba-e2e; the project name is a constant here and
# is never read from the environment). It stops the API this script started. Nothing is done to the default `bba` project.

set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"
[[ -f CLAUDE.md && -d backend && -d web && -d db ]] || { echo "e2e: run from the BBA repository" >&2; exit 2; }

readonly PROJECT="bba-e2e"
readonly COMPOSE_FILE="$ROOT/docker-compose.yml"
readonly PG_PORT=54330 SMTP_PORT=10260 MAIL_UI_PORT=18035 S3_PORT=19010 API_PORT=18080 WEB_PORT=14200

keep=0 replace=0 playwright_args=()
while [[ $# -gt 0 ]]; do
  case "$1" in
    --keep) keep=1 ;;
    --replace) replace=1 ;;
    --) shift; playwright_args=("$@"); break ;;
    *) echo "e2e: unknown option $1 (arguments for Playwright go after --)" >&2; exit 2 ;;
  esac
  shift
done

# Ports for every compose call, exported once: a call without them would see the stack drifted to the default ports.
export BBA_PG_PORT=$PG_PORT BBA_MAILPIT_SMTP_PORT=$SMTP_PORT BBA_MAILPIT_UI_PORT=$MAIL_UI_PORT BBA_S3_PORT=$S3_PORT
compose() { docker compose -p "$PROJECT" -f "$COMPOSE_FILE" "$@"; }
listening() { lsof -tiTCP:"$1" -sTCP:LISTEN 2>/dev/null || true; }

# --- preflight: fail before anything starts -------------------------------------------------------------------------
[[ -n "${BBA_DEMO_PASSWORD:-}" ]] || { echo 'e2e: set BBA_DEMO_PASSWORD (the demo password of db/seeds/README.md, "Demo users")' >&2; exit 2; }
docker info >/dev/null 2>&1 || { echo "e2e: Docker is not running" >&2; exit 2; }
node_major=$(node -p 'process.versions.node.split(".")[0]' 2>/dev/null || echo 0)
[[ $node_major -ge 26 ]] || { echo "e2e: Node 26 or later is required (web/.nvmrc), found $(node --version 2>/dev/null || echo none)" >&2; exit 2; }
[[ -d web/node_modules ]] || { echo "e2e: run npm ci in web/ first" >&2; exit 2; }

if [[ -n "$(compose ps -aq 2>/dev/null)" ]]; then
  if [[ $replace -eq 1 ]]; then
    echo "e2e: removing the stack of an earlier run (project $PROJECT)"
    compose down -v --remove-orphans
  else
    echo "e2e: the $PROJECT stack already exists (an earlier --keep or a run in progress). Use --replace to delete it and start again." >&2
    exit 2
  fi
fi
for port in $PG_PORT $SMTP_PORT $MAIL_UI_PORT $S3_PORT $API_PORT $WEB_PORT; do
  [[ -z "$(listening "$port")" ]] || { echo "e2e: port $port is in use (another e2e run, or something else); free it first" >&2; exit 2; }
done

work="$(mktemp -d)"
api_log="$work/api.log"
api_pid=""

cleanup() {
  status=$?
  trap - EXIT INT TERM
  if [[ -n "$api_pid" ]]; then
    kill "$api_pid" 2>/dev/null || true
    # Gradle may leave the application JVM running: stop whatever still listens on the API port (this port only).
    for _ in 1 2 3 4 5 6 7 8 9 10; do [[ -z "$(listening $API_PORT)" ]] && break; sleep 1; done
    leftover="$(listening $API_PORT)"
    [[ -z "$leftover" ]] || kill $leftover 2>/dev/null || true
  fi
  if [[ $keep -eq 1 ]]; then
    echo "e2e: stack kept (project $PROJECT; database on 127.0.0.1:$PG_PORT, mail on http://localhost:$MAIL_UI_PORT); API log: $api_log"
  else
    compose down -v --remove-orphans >/dev/null 2>&1 || true
    [[ $status -eq 0 ]] || echo "e2e: failed; the API log is $api_log" >&2
  fi
  exit $status
}
trap cleanup EXIT INT TERM

# --- the stack ------------------------------------------------------------------------------------------------------
echo "==> database, mail catcher and file store ($PROJECT)"
compose up -d --wait postgres mailpit storage
compose run --rm migrate >/dev/null
compose run --rm seed >/dev/null

echo "==> API on :$API_PORT"
# Canonical properties on the command line win over application-dev.yml (which names the development ports).
api_args="--spring.profiles.active=dev --server.port=$API_PORT"
api_args+=" --spring.datasource.url=jdbc:postgresql://127.0.0.1:$PG_PORT/bba --spring.mail.port=$SMTP_PORT"
api_args+=" --bba.http.allowed-origins=http://localhost:$WEB_PORT --bba.mail.web-base-url=http://localhost:$WEB_PORT"
api_args+=" --bba.storage.endpoint=http://127.0.0.1:$S3_PORT"
(
  cd backend
  # shellcheck disable=SC2086  # BBA_GRADLE_ARGS holds several arguments on purpose
  exec ./gradlew :app:bootRun --args="$api_args" ${BBA_GRADLE_ARGS:-}
) >"$api_log" 2>&1 &
api_pid=$!

ready=0
for _ in $(seq 1 180); do
  kill -0 "$api_pid" 2>/dev/null || { echo "e2e: the API stopped while starting; see $api_log" >&2; exit 1; }
  if [[ "$(curl -s -o /dev/null -w '%{http_code}' "http://localhost:$API_PORT/v3/api-docs" || true)" == 200 ]]; then ready=1; break; fi
  sleep 1
done
[[ $ready -eq 1 ]] || { echo "e2e: the API did not answer within 3 minutes; see $api_log" >&2; exit 1; }

# The overrides took: a write from the e2e web origin passes the CSRF check (it answers a validation error, not CSRF_TOKEN_INVALID).
csrf=$(curl -s -X POST "http://localhost:$API_PORT/api/v1/auth/sign-in" -H "Origin: http://localhost:$WEB_PORT" \
  -H 'X-XSRF-TOKEN: probe' -H 'Cookie: XSRF-TOKEN=probe' -H 'Content-Type: application/json' -d '{}')
[[ "$csrf" != *CSRF_TOKEN_INVALID* ]] || { echo "e2e: the API does not accept the e2e web origin (allowed-origins override failed)" >&2; exit 1; }

# --- the specs ------------------------------------------------------------------------------------------------------
echo "==> e2e specs"
export BBA_E2E_WEB_URL="http://localhost:$WEB_PORT" BBA_E2E_API_URL="http://localhost:$API_PORT" BBA_MAILPIT_URL="http://127.0.0.1:$MAIL_UI_PORT"
(cd web && npm run -s e2e -- ${playwright_args[@]+"${playwright_args[@]}"})
