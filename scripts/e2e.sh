#!/usr/bin/env bash
#
# Runs the web e2e specs on a stack of their own (ADR-0011, amended): a separate PostgreSQL, Mailpit and file store (the compose file of
# the repository under the project name bba-e2e, on other ports, loaded from db/migrations and db/seeds), the API on its own
# port and an `ng serve` of its own. The development stack (ports 54320, 10250, 18025, 19000, 8080, 4200) and its data are never used.
#
#   BBA_DEMO_PASSWORD=<db/seeds/README.md> scripts/e2e.sh                       every spec, then remove the stack
#   BBA_DEMO_PASSWORD=... scripts/e2e.sh -- e2e/journal.spec.ts                  arguments after -- go to Playwright
#   scripts/e2e.sh --affected              only the spec files a change can affect (scripts/e2e-affected.mjs, web/README.md): those
#                                          whose inputs changed since they last passed. With none, it says so, writes the ready file
#                                          and exits 0 without starting the stack. Arguments after -- are refused with it.
#   scripts/e2e.sh --all                   every spec, and fills the ledger and the footprints (the same as no flag, but refuses -- arguments)
#   scripts/e2e.sh --keep                  leave the stack up afterwards (to look at a failure); the next run needs --replace
#   scripts/e2e.sh --replace               first remove a bba-e2e stack left by an earlier run (its data is deleted)
#   scripts/e2e.sh --lane 3                run on lane 3: project bba-e2e-3, every port moved up by 3
#   scripts/e2e.sh --lane auto             take the first free lane (0 to 9), so several worktrees run their specs at once
#
# Lanes (user, 2026-12-08): lane 0 is the historical stack (project bba-e2e, ports 54330, 10260, 18035, 19010, 18080, 14200);
# lane N (1 to 9) is project bba-e2e-N with each of those ports plus N. `BBA_E2E_LANE` sets the lane when no --lane is given
# (scripts/verify.sh --e2e passes the environment through). A lane is claimed with an atomic lock directory under the user's
# temporary directory, holding the claiming script's pid; a lock whose pid is gone is taken over. --replace never crosses lanes.
#
# The API runs from its boot jar: `./gradlew :app:bootJar` builds it in the foreground, then `java -jar` runs it in the background,
# so no Gradle build stays open during the specs (scripts/verify.sh --e2e runs `./gradlew check` beside them, and two Gradle builds
# must not run in backend/ at once).
#
# Environment: BBA_DEMO_PASSWORD (required), BBA_GRADLE_ARGS and GRADLE_USER_HOME as in scripts/verify.sh (for example the
# -Dorg.gradle.java.installations.paths=... a machine needs to find JDK 21), BBA_JAVA_HOME (the JDK 21 that runs the jar; default
# the Homebrew openjdk@21 path, as infra/aws-demo/scripts/deploy.sh), BBA_E2E_READY_FILE (when set, the script writes the lane
# number into that file once the API answers, i.e. when its Gradle build is over and its ports are bound; verify.sh waits for it),
# BBA_E2E_DIST=1 (the specs run on the production build, web/dist/web/browser, served by web/e2e/support/serve-dist.mjs instead
# of `ng serve`; the script refuses a build older than the web sources. scripts/verify.sh --e2e sets it after its own build).
#
# The ledger (web/.state/e2e-ledger.json, gitignored): with --affected, with --all and with no flag and no arguments for Playwright, the
# script sets BBA_E2E_JSON_REPORT and BBA_E2E_API_LOG (files in its work directory; the log of /api requests is written by
# serve-dist.mjs, so only on the production build, BBA_E2E_DIST=1) and, after Playwright, runs `scripts/e2e-affected.mjs record` with
# Playwright's exit code: it records the spec files whose every test passed (and what backend modules each called) and nothing when
# the run was interrupted (TERM or INT never reach it) or crashed. A run with arguments for Playwright (a filter) records nothing.
# BBA_E2E_SUMMARY_FILE, when set, receives the selector's summary lines (scripts/verify.sh prints them).
#
# Timing: each phase prints one greppable line `e2e-time: <phase> <seconds> s` (whole seconds, the phase's own duration, not a running
# total): compose-up, migrate, seed, api-build (the `bootJar` Gradle build), api-ready (from the java start to the CSRF probe), specs (the whole Playwright run,
# including the `ng serve` start), web-ready (inside specs: Playwright's global setup prints it once the web server answers, so
# specs minus web-ready is the browser run itself), total (script start to the end of the specs) and teardown. A failed run prints
# the lines of the phases it reached. Parse with: grep '^e2e-time:'.
#
# Signals: TERM or INT (Ctrl-C) during any phase stops the run within about 20 s and exits 143 / 130. Every long command (compose,
# the Gradle build, Playwright) runs as a background job the script `wait`s for, because bash runs a trap only between foreground
# commands but interrupts `wait` at once; the cleanup then stops that job and its descendants (Playwright, its web server, the
# browsers), whatever still listens on this lane's web and API ports, the API and the lane's containers.
#
# Teardown removes only this project's containers and volumes (`down -v` on bba-e2e or bba-e2e-N; the project name is built
# here from the lane's single digit, never read whole from the environment). It stops the API (the java process) this script started. Nothing is done to the default `bba` project.

set -euo pipefail
E2E_T_START=$SECONDS
E2E_T_MARK=$SECONDS
# Prints the seconds since the previous mark under the phase name $1, and moves the mark.
phase_done() { printf 'e2e-time: %-11s %4d s\n' "$1" $((SECONDS - E2E_T_MARK)); E2E_T_MARK=$SECONDS; }
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"
[[ -f CLAUDE.md && -d backend && -d web && -d db ]] || { echo "e2e: run from the BBA repository" >&2; exit 2; }

readonly COMPOSE_FILE="$ROOT/docker-compose.yml"

keep=0 replace=0 playwright_args=() lane="${BBA_E2E_LANE:-0}" mode=default
while [[ $# -gt 0 ]]; do
  case "$1" in
    --keep) keep=1 ;;
    --replace) replace=1 ;;
    --affected) mode=affected ;;
    --all) mode=all ;;
    --lane) shift; lane="${1:-}" ;;
    --) shift; playwright_args=("$@"); break ;;
    *) echo "e2e: unknown option $1 (arguments for Playwright go after --)" >&2; exit 2 ;;
  esac
  shift
done

[[ $mode == default || ${#playwright_args[@]} -eq 0 ]] || { echo "e2e: arguments after -- cannot go with --$mode (the selector picks the specs)" >&2; exit 2; }

# --- which specs: scripts/e2e-affected.mjs (before any lane, Docker or build: with nothing to run the stack never starts) -------------
node_major=$(node -p 'process.versions.node.split(".")[0]' 2>/dev/null || echo 0)
[[ $node_major -ge 26 ]] || { echo "e2e: Node 26 or later is required (web/.nvmrc), found $(node --version 2>/dev/null || echo none)" >&2; exit 2; }
pending="" record_run=0
if [[ $mode != default || ${#playwright_args[@]} -eq 0 ]]; then
  pending="$(mktemp "${TMPDIR:-/tmp}/bba-e2e-pending.XXXXXX")"
  trap 'rm -f "$pending"' EXIT
  select_args=(select --pending "$pending")
  [[ $mode == affected ]] || select_args+=(--all)
  selector_err="$(mktemp "${TMPDIR:-/tmp}/bba-e2e-selector.XXXXXX")"
  selected="" select_status=0
  selected="$(node scripts/e2e-affected.mjs "${select_args[@]}" 2>"$selector_err")" || select_status=$?
  cat "$selector_err" >&2
  [[ -z "${BBA_E2E_SUMMARY_FILE:-}" ]] || cp "$selector_err" "$BBA_E2E_SUMMARY_FILE"
  rm -f "$selector_err"
  if [[ $select_status -ne 0 ]]; then
    if [[ $mode == affected ]]; then echo "e2e: the spec selector failed" >&2; rm -f "$pending"; exit 1; fi
    echo "e2e: the spec selector failed; this run records nothing" >&2
  else
    record_run=1
    if [[ $mode == affected ]]; then
      if [[ -z "$selected" ]]; then
        echo "e2e: no spec file is affected (each one is unchanged since it last passed); nothing to run, no stack started"
        [[ -z "${BBA_E2E_READY_FILE:-}" ]] || echo "none" >"$BBA_E2E_READY_FILE"
        rm -f "$pending"
        exit 0
      fi
      while IFS= read -r spec; do playwright_args+=("$spec"); done <<<"$selected"
    fi
  fi
fi

listening() { lsof -tiTCP:"$1" -sTCP:LISTEN 2>/dev/null || true; }
lock_root="${TMPDIR:-/tmp}"
lock_root="${lock_root%/}"
lane_lock=""
# Claims lane $1 (atomic mkdir); a lock left by a process that no longer runs is taken over.
claim_lane() {
  local dir="$lock_root/bba-e2e-lane-$1.lock"
  if mkdir "$dir" 2>/dev/null; then echo $$ >"$dir/pid"; lane_lock="$dir"; return 0; fi
  local owner; owner="$(cat "$dir/pid" 2>/dev/null || true)"
  if [[ -n "$owner" ]] && ! kill -0 "$owner" 2>/dev/null; then echo $$ >"$dir/pid"; lane_lock="$dir"; return 0; fi
  return 1
}
lane_ports_free() {
  local n=$1 p
  for p in $((54330 + n)) $((10260 + n)) $((18035 + n)) $((19010 + n)) $((18080 + n)) $((14200 + n)); do
    [[ -z "$(listening "$p")" ]] || return 1
  done
}
lane_project() { if [[ $1 -eq 0 ]]; then echo "bba-e2e"; else echo "bba-e2e-$1"; fi; }
if [[ "$lane" == auto ]]; then
  picked=""
  for n in 0 1 2 3 4 5 6 7 8 9; do
    claim_lane "$n" || continue
    if lane_ports_free "$n" && [[ -z "$(docker compose -p "$(lane_project "$n")" -f "$COMPOSE_FILE" ps -aq 2>/dev/null)" ]]; then
      picked=$n; break
    fi
    rm -f "$lane_lock/pid"; rmdir "$lane_lock" 2>/dev/null || true; lane_lock=""
  done
  [[ -n "$picked" ]] || { echo "e2e: no free lane (0 to 9)" >&2; exit 2; }
  lane=$picked
elif [[ "$lane" =~ ^[0-9]$ ]]; then
  claim_lane "$lane" || { echo "e2e: lane $lane is in use by another run (lock $lock_root/bba-e2e-lane-$lane.lock); try --lane auto" >&2; exit 2; }
else
  echo "e2e: --lane takes a digit 0 to 9 or auto, got '$lane'" >&2; exit 2
fi
readonly LANE=$lane
PROJECT="$(lane_project "$LANE")"
readonly PROJECT
readonly PG_PORT=$((54330 + LANE)) SMTP_PORT=$((10260 + LANE)) MAIL_UI_PORT=$((18035 + LANE)) S3_PORT=$((19010 + LANE))
readonly API_PORT=$((18080 + LANE)) WEB_PORT=$((14200 + LANE))
release_lane() {
  [[ -z "$pending" ]] || rm -f "$pending"
  [[ -z "$lane_lock" ]] || { rm -f "$lane_lock/pid"; rmdir "$lane_lock" 2>/dev/null || true; }
}
trap release_lane EXIT
echo "e2e: lane $LANE (project $PROJECT; web :$WEB_PORT, API :$API_PORT, database :$PG_PORT)"

# Ports for every compose call, exported once: a call without them would see the stack drifted to the default ports.
export BBA_PG_PORT=$PG_PORT BBA_MAILPIT_SMTP_PORT=$SMTP_PORT BBA_MAILPIT_UI_PORT=$MAIL_UI_PORT BBA_S3_PORT=$S3_PORT
compose() { docker compose -p "$PROJECT" -f "$COMPOSE_FILE" "$@"; }

# --- preflight: fail before anything starts -------------------------------------------------------------------------
[[ -n "${BBA_DEMO_PASSWORD:-}" ]] || { echo 'e2e: set BBA_DEMO_PASSWORD (the demo password of db/seeds/README.md, "Demo users")' >&2; exit 2; }
docker info >/dev/null 2>&1 || { echo "e2e: Docker is not running" >&2; exit 2; }
[[ -d web/node_modules ]] || { echo "e2e: run npm ci in web/ first" >&2; exit 2; }
java_bin="${BBA_JAVA_HOME:-/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home}/bin/java"
[[ -x "$java_bin" ]] || { echo "e2e: no JDK 21 at $java_bin; set BBA_JAVA_HOME to a JDK 21 home" >&2; exit 2; }
if [[ "${BBA_E2E_DIST:-}" == 1 ]]; then
  # The specs would test an older build without a word: refuse a dist older than any web source or config.
  dist_index=web/dist/web/browser/index.html
  [[ -f "$dist_index" ]] || { echo "e2e: BBA_E2E_DIST=1 but there is no production build; run npx ng build in web/" >&2; exit 2; }
  newer="$(find web/projects web/angular.json web/package-lock.json web/tsconfig.json -newer "$dist_index" -type f -print 2>/dev/null | head -n 1)"
  [[ -z "$newer" ]] || { echo "e2e: the production build is older than $newer; run npx ng build in web/" >&2; exit 2; }
fi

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
fg_pid=""   # the tracked command running now (see `track`)

# Prints pid $1 and every descendant of it, one per line, parents first (read before anything is killed: a killed parent orphans its children).
tree_pids() { local c; echo "$1"; for c in $(pgrep -P "$1" 2>/dev/null || true); do tree_pids "$c"; done; }
# Runs "$@" as a background job and waits for it, so that a TERM or INT reaches the trap at once; returns the command's status.
track() { local rc=0; "$@" & fg_pid=$!; wait "$fg_pid" || rc=$?; fg_pid=""; return $rc; }

cleanup() {
  status=$?
  trap '' INT TERM   # the cleanup is not interrupted halfway: it would leave the stack up
  printf 'e2e-time: %-11s %4d s\n' total $((SECONDS - E2E_T_START))
  E2E_T_MARK=$SECONDS
  if [[ -n "$fg_pid" ]] && kill -0 "$fg_pid" 2>/dev/null; then
    # The command that was running (compose, Gradle, Playwright with its web server and browsers): TERM the whole tree, KILL what stays.
    pids="$(tree_pids "$fg_pid")"
    kill $pids 2>/dev/null || true
    for _ in 1 2 3 4 5 6 7 8 9 10; do kill -0 "$fg_pid" 2>/dev/null || break; sleep 1; done
    for p in $pids; do if kill -0 "$p" 2>/dev/null; then kill -KILL "$p" 2>/dev/null || true; fi; done
  fi
  fg_pid=""
  # Whatever still listens on this lane's web port (this port only): a web server that outlived Playwright.
  leftover="$(listening $WEB_PORT)"
  if [[ -n "$leftover" ]]; then
    kill $leftover 2>/dev/null || true
    for _ in 1 2 3 4 5; do [[ -z "$(listening $WEB_PORT)" ]] && break; sleep 1; done
    leftover="$(listening $WEB_PORT)"
    [[ -z "$leftover" ]] || kill -KILL $leftover 2>/dev/null || true
  fi
  if [[ -n "$api_pid" ]]; then
    kill "$api_pid" 2>/dev/null || true
    # Stop whatever still listens on the API port (this port only), should the JVM outlive its kill.
    for _ in 1 2 3 4 5 6 7 8 9 10; do [[ -z "$(listening $API_PORT)" ]] && break; sleep 1; done
    leftover="$(listening $API_PORT)"
    [[ -z "$leftover" ]] || kill $leftover 2>/dev/null || true
  fi
  if [[ $keep -eq 1 ]]; then
    echo "e2e: stack kept (project $PROJECT; database on 127.0.0.1:$PG_PORT, mail on http://localhost:$MAIL_UI_PORT); API log: $api_log"
  else
    compose down -v --remove-orphans >/dev/null 2>&1 || true
    phase_done teardown
    [[ $status -eq 0 ]] || echo "e2e: failed; the API log is $api_log" >&2
  fi
  release_lane
  exit $status
}
trap cleanup EXIT
trap 'exit 130' INT   # no effect when a parent shell started this script with & (INT is then ignored); verify.sh sends TERM
trap 'exit 143' TERM

# --- the stack ------------------------------------------------------------------------------------------------------
echo "==> database, mail catcher and file store ($PROJECT)"
E2E_T_MARK=$SECONDS
track compose up -d --wait postgres mailpit storage
phase_done compose-up
track compose run --rm migrate >/dev/null
phase_done migrate
track compose run --rm seed >/dev/null
phase_done seed

echo "==> API on :$API_PORT"
# The jar of the version in backend/build.gradle.kts, never the first one in the directory (older builds stay there), as deploy.sh.
BACKEND_VERSION="$(sed -n 's/^[[:space:]]*version = "\(.*\)"[[:space:]]*$/\1/p' backend/build.gradle.kts | head -n 1)"
api_jar="$ROOT/backend/app/build/libs/app-$BACKEND_VERSION.jar"
E2E_T_MARK=$SECONDS
build_api() {
  (
    cd backend
    # shellcheck disable=SC2086  # BBA_GRADLE_ARGS holds several arguments on purpose
    ./gradlew :app:bootJar ${BBA_GRADLE_ARGS:-}
  ) >"$api_log" 2>&1
}
track build_api || { echo "e2e: the API build (bootJar) failed; see $api_log" >&2; exit 1; }
[[ -n "$BACKEND_VERSION" && -f "$api_jar" ]] || { echo "e2e: no boot jar $api_jar (version of backend/build.gradle.kts) after the build" >&2; exit 1; }
phase_done api-build
# Canonical properties on the command line win over application-dev.yml (which names the development ports).
api_args=(
  --spring.profiles.active=dev --server.port="$API_PORT"
  --spring.datasource.url="jdbc:postgresql://127.0.0.1:$PG_PORT/bba" --spring.mail.port="$SMTP_PORT"
  --bba.http.allowed-origins="http://localhost:$WEB_PORT" --bba.mail.web-base-url="http://localhost:$WEB_PORT"
  --bba.storage.endpoint="http://127.0.0.1:$S3_PORT"
)
E2E_T_MARK=$SECONDS
# exec: the background process is the JVM itself, so killing api_pid stops the API.
(
  cd backend/app
  exec "$java_bin" -jar "$api_jar" "${api_args[@]}"
) >>"$api_log" 2>&1 &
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
phase_done api-ready
# Tells scripts/verify.sh --e2e that the API is up: the Gradle build is over and the lane's ports are bound.
[[ -z "${BBA_E2E_READY_FILE:-}" ]] || echo "$LANE" >"$BBA_E2E_READY_FILE"

# --- the specs ------------------------------------------------------------------------------------------------------
echo "==> e2e specs"
# Playwright's global setup reads the start time to print `web-ready` (the web server answered).
export BBA_E2E_SPECS_START_MS="$(python3 -c 'import time; print(int(time.time()*1000))')"
export BBA_E2E_WEB_URL="http://localhost:$WEB_PORT" BBA_E2E_API_URL="http://localhost:$API_PORT" BBA_MAILPIT_URL="http://127.0.0.1:$MAIL_UI_PORT"
run_playwright() { (cd web && npm run -s e2e -- ${playwright_args[@]+"${playwright_args[@]}"}); }
if [[ $record_run -eq 1 ]]; then
  # Playwright's JSON report and serve-dist's log of /api requests (BBA_E2E_DIST=1 only), for `record` below.
  export BBA_E2E_JSON_REPORT="$work/report.json" BBA_E2E_API_LOG="$work/api-requests.log"
fi
pw_status=0
track run_playwright || pw_status=$?
phase_done specs
# Only here, in the normal path: a TERM or INT during Playwright ran the trap (exit 143 / 130) and never gets this far.
if [[ $record_run -eq 1 && -f "${BBA_E2E_JSON_REPORT:-}" ]]; then
  node scripts/e2e-affected.mjs record --pending "$pending" --report "$BBA_E2E_JSON_REPORT" --log "$BBA_E2E_API_LOG" --exit-code "$pw_status" \
    || echo "e2e: recording the ledger failed (the run's result stands)" >&2
fi
[[ -z "$pending" ]] || rm -f "$pending"
exit $pw_status
