#!/usr/bin/env bash
#
# The one gate run before each commit request (ADR-0011 as amended: its CI checks run here until a git host exists).
#
#   scripts/verify.sh               contract, design system, web, backend
#   scripts/verify.sh --no-backend  skip ./gradlew check (no Docker at hand)
#   scripts/verify.sh --no-web      skip the web checks
#   scripts/verify.sh --full        web: every unit test (npm test) instead of the affected ones; backend: also the volume
#                                   tests (query plans at three years of data, about a million rows)
#   scripts/verify.sh --e2e         also the web e2e specs THAT THE CHANGE CAN AFFECT (scripts/e2e.sh --affected: the spec files whose
#                                   inputs changed since they last passed, scripts/e2e-affected.mjs), not the whole suite; the
#                                   summary says so and prints the selector's line (`N of 140 spec files selected ...`). With none
#                                   selected the stack is not started and the step passes.
#   scripts/verify.sh --e2e-all     also every e2e spec (scripts/e2e.sh --all), which also fills the ledger and the footprints; the
#                                   run before a push of a wave's end and before a parity release.
#                                   Both run the specs on a stack of their own that scripts/e2e.sh starts
#                                   and removes (needs Docker and BBA_DEMO_PASSWORD; web/README.md). When the backend check
#                                   runs too, it runs beside the e2e specs: e2e.sh starts in the background, verify waits until
#                                   its API is up (its Gradle build over, its ports bound), runs ./gradlew check, then waits for
#                                   the specs and prints their log under "web: e2e (own stack)" (the gate takes about the longer
#                                   of the two, not the sum). The log file stays in the temporary directory; its path is printed.
#                                   Ctrl-C or TERM, in any phase, stops the running step (its whole process tree, the Gradle build
#                                   included) and the specs, whose own cleanup removes the stack, then exits 130 (INT) or 143 (TERM),
#                                   within about 20 s. Every step runs as a background job that verify `wait`s for, because bash runs
#                                   a trap only between foreground commands but interrupts `wait` at once (a step's stdin is then
#                                   /dev/null, as for any background job).
#                                   The specs run on the production build this script has just made (BBA_E2E_DIST=1:
#                                   web/e2e/support/serve-dist.mjs serves it, not `ng serve`).
#
# Whenever the web checks run, so does `e2e selection (map check, self-test)`: `node scripts/e2e-affected.mjs check` (every spec is
# mapped) and `node --test scripts/e2e-affected.test.mjs`.
#
# The web checks also include `web: secure context` (`web/scripts/secure-context-check.mjs`): the AWS demo was plain HTTP until 2026-12-23 (backlog B-074), so
# `crypto.randomUUID`, `crypto.subtle`, `navigator.clipboard` and the like are used only inside the core/ui wrappers.
#
# Every step runs even after a failure, so one run lists every problem; the exit code is 1 if any step failed.
# Environment passed through: GRADLE_USER_HOME, and BBA_GRADLE_ARGS for extra Gradle arguments (for example the
# -Dorg.gradle.java.installations.paths=... a machine needs to find JDK 21).

set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"
[[ -f CLAUDE.md && -d backend && -d web && -d db ]] || { echo "verify: run from the BBA repository" >&2; exit 2; }

backend=1 web=1 full=0 e2e=0 e2e_flag=
for arg in "$@"; do
  case "$arg" in
    --no-backend) backend=0 ;;
    --no-web) web=0 ;;
    --full) full=1 ;;
    --e2e) e2e=1; [[ $e2e_flag == --all ]] || e2e_flag=--affected ;;
    --e2e-all) e2e=1; e2e_flag=--all ;;
    *) echo "verify: unknown option $arg" >&2; exit 2 ;;
  esac
done

failed=()
passed=()

# The e2e run started beside the backend check (--e2e with web and backend): its pid, log, ready file and start second.
e2e_pid="" e2e_log="" e2e_ready="" e2e_start=0
e2e_summary="" e2e_label="web: e2e (own stack)"
if [[ $e2e_flag == --affected ]]; then e2e_label="web: e2e (own stack), AFFECTED specs only (--e2e); --e2e-all runs the whole suite"; fi
if [[ $e2e_flag == --all ]]; then e2e_label="web: e2e (own stack), ALL specs (--e2e-all)"; fi
step_pid=""   # the step running now (see `step`)
tree_pids() { local c; echo "$1"; for c in $(pgrep -P "$1" 2>/dev/null || true); do tree_pids "$c"; done; }   # pid and descendants, parents first
stop_step() { # idempotent: TERM the running step and everything under it (a step may be a function in a subshell), KILL what stays
  [[ -n "$step_pid" ]] || return 0
  local pids p
  pids="$(tree_pids "$step_pid")"
  kill -TERM $pids 2>/dev/null || true
  for _ in 1 2 3 4 5 6 7 8 9 10; do kill -0 "$step_pid" 2>/dev/null || break; sleep 1; done
  for p in $pids; do if kill -0 "$p" 2>/dev/null; then kill -KILL "$p" 2>/dev/null || true; fi; done
  step_pid=""
}
stop_e2e() { # idempotent: stops the background e2e run, if any, so its own trap removes the stack
  if [[ -n "$e2e_pid" ]]; then
    kill -TERM "$e2e_pid" 2>/dev/null || true
    wait "$e2e_pid" 2>/dev/null || true
    e2e_pid=""
  fi
}
trap 'stop_step; stop_e2e' EXIT
trap 'stop_step; stop_e2e; exit 130' INT
trap 'stop_step; stop_e2e; exit 143' TERM

step() { # <name> <command...>
  local name="$1" rc=0
  shift
  local start=$SECONDS
  printf '\n==> %s\n' "$name"
  "$@" & step_pid=$!
  wait "$step_pid" || rc=$?
  step_pid=""
  if [[ $rc -eq 0 ]]; then
    passed+=("$name ($((SECONDS - start)) s)")
  else
    failed+=("$name")
    printf '!!! %s failed\n' "$name" >&2
  fi
}

in_web() { (cd "$ROOT/web" && "$@"); }
in_backend() { (cd "$ROOT/backend" && "$@"); }

# --- contract and design system: no build needed ----------------------------------------------------------------
step "contract-check" python3 -I scripts/contract-check.py
step "doc budget" bash scripts/doc-budget.sh   # CLAUDE.md files and skills stay small (docs/harness.md)
step "doc links" python3 -I scripts/doc-links.py   # paths exist, no decision lives in ~/.claude/plans, ADR states agree
step "versions in step" python3 -I scripts/version.py check   # ADR-0025: web, backend and database agree until production
step "contrast pairs" python3 -I .claude/skills/design-system/scripts/contrast-check.py
step "token inventory" python3 -I .claude/skills/design-system/scripts/contrast-check.py --check-inventory
step "token stylesheet" python3 -I .claude/skills/design-system/scripts/export-css.py --check
step "design audit" bash .claude/skills/design-system/scripts/design-audit.sh

# --- web ---------------------------------------------------------------------------------------------------------
if [[ $web -eq 1 ]]; then
  node_major=$(node -p 'process.versions.node.split(".")[0]' 2>/dev/null || echo 0)
  if [[ $node_major -lt 26 ]]; then
    failed+=("web: Node 26 or later is required (web/.nvmrc), found $(node --version 2>/dev/null || echo none)")
  elif [[ ! -d web/node_modules ]]; then
    failed+=("web: run npm ci in web/ first")
  else
    step "web: generated client" in_web npm run -s api:generate
    step "web: formatter" in_web npx prettier --check .
    step "web: import boundaries" in_web bash scripts/check-boundaries.sh
    step "web: write locks" in_web node scripts/write-lock-check.mjs   # GEN-10: no write button pressed twice
    step "web: secure context" in_web node scripts/secure-context-check.mjs   # plain HTTP (B-074): no crypto.subtle, randomUUID, clipboard outside the wrappers
    step "web: translations" in_web node scripts/i18n-check.mjs
    step "e2e selection (map check, self-test)" bash -c 'node scripts/e2e-affected.mjs check && node --test --test-reporter=dot scripts/e2e-affected.test.mjs'
    if [[ $full -eq 1 ]]; then
      step "web: unit tests (all)" in_web npx ng test --no-watch
    else
      step "web: unit tests (affected)" in_web node scripts/test-affected.mjs
    fi
    step "web: production build" in_web npx ng build --stats-json
    step "web: initial bundle" in_web node scripts/check-initial.mjs
    if [[ $e2e -eq 1 ]]; then
      if [[ $backend -eq 1 ]] && docker info >/dev/null 2>&1; then
        # Beside the backend check: e2e.sh builds its API jar with Gradle first, so ./gradlew check starts only once the e2e
        # API is up (the ready file); the lane's ports are bound by then, which keeps Testcontainers off lane 0's 54330.
        e2e_log="$(mktemp "${TMPDIR:-/tmp}/bba-verify-e2e-log.XXXXXX")"
        e2e_ready="$(mktemp "${TMPDIR:-/tmp}/bba-verify-e2e-ready.XXXXXX")"
        e2e_summary="$(mktemp "${TMPDIR:-/tmp}/bba-verify-e2e-summary.XXXXXX")"
        rm -f "$e2e_ready"   # only the fresh path is wanted: e2e.sh creates the file when its API is up
        printf '\n==> %s started in the background; log %s\n' "$e2e_label" "$e2e_log"
        e2e_start=$SECONDS
        BBA_E2E_DIST=1 BBA_E2E_READY_FILE="$e2e_ready" BBA_E2E_SUMMARY_FILE="$e2e_summary" bash scripts/e2e.sh "$e2e_flag" >"$e2e_log" 2>&1 &
        e2e_pid=$!
        while [[ ! -e "$e2e_ready" ]] && kill -0 "$e2e_pid" 2>/dev/null; do sleep 2; done
        if [[ -e "$e2e_ready" ]]; then
          echo "verify: the e2e API is up (lane $(cat "$e2e_ready" 2>/dev/null || true)); the backend check runs beside the specs"
        else
          echo "verify: the e2e run ended before its API was up; the backend check runs now" >&2
        fi
      else
        e2e_summary="$(mktemp "${TMPDIR:-/tmp}/bba-verify-e2e-summary.XXXXXX")"
        step "$e2e_label" env BBA_E2E_DIST=1 BBA_E2E_SUMMARY_FILE="$e2e_summary" bash scripts/e2e.sh "$e2e_flag"
      fi
    fi
  fi
fi

# --- backend -----------------------------------------------------------------------------------------------------
if [[ $backend -eq 1 ]]; then
  if ! docker info >/dev/null 2>&1; then
    failed+=("backend: Docker is not running (the api tests use Testcontainers); start it or pass --no-backend")
  else
    # shellcheck disable=SC2086  # BBA_GRADLE_ARGS holds several arguments on purpose
    volume=""
    [[ $full -eq 1 ]] && volume="-PvolumeTests"
    step "backend: ./gradlew check (tests, ktlint, architecture, registries, OpenAPI snapshot${volume:+, volume tests})" in_backend ./gradlew check ${volume} ${BBA_GRADLE_ARGS:-}
  fi
fi

# --- the e2e run started beside the backend check ----------------------------------------------------------------
if [[ -n "$e2e_pid" ]]; then
  e2e_status=0
  wait "$e2e_pid" || e2e_status=$?
  e2e_pid=""
  printf '\n==> %s\n' "$e2e_label"
  cat "$e2e_log"
  [[ -z "$e2e_ready" ]] || rm -f "$e2e_ready"
  if [[ $e2e_status -eq 0 ]]; then
    passed+=("$e2e_label ($((SECONDS - e2e_start)) s)")
  else
    failed+=("$e2e_label")
    printf '!!! %s failed (exit %s); its log: %s\n' "$e2e_label" "$e2e_status" "$e2e_log" >&2
  fi
  printf 'verify: e2e log kept at %s\n' "$e2e_log"
fi
if [[ -n "$e2e_summary" ]]; then
  # The selector's own lines (`N of 140 spec files selected ...`), printed loudly because --e2e is no longer the whole suite.
  e2e_selector="$(cat "$e2e_summary" 2>/dev/null || true)"
  rm -f "$e2e_summary"
fi

printf '\n==> summary\n'
for item in "${passed[@]}"; do printf '  ok      %s\n' "$item"; done
if [[ $e2e -eq 1 ]]; then
  if [[ $e2e_flag == --affected ]]; then
    printf '\n  !!! e2e: ONLY THE AFFECTED SPEC FILES ran (--e2e), not the whole suite; verify.sh --e2e-all runs every spec.\n'
  else
    printf '\n  e2e: the WHOLE suite ran (--e2e-all).\n'
  fi
  [[ -z "${e2e_selector:-}" ]] || printf '  %s\n' "${e2e_selector//$'\n'/$'\n  '}"
  printf '\n'
fi
if [[ ${#failed[@]} -gt 0 ]]; then
  for item in "${failed[@]}"; do printf '  FAILED  %s\n' "$item"; done
  exit 1
fi
[[ $backend -eq 1 && $web -eq 1 ]] && printf 'verify: all checks passed\n' || printf 'verify: the checks that ran passed (some were skipped by option)\n'
