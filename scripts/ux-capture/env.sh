# Sourced, not run: sets the environment for the capture against one isolated e2e lane (README.md).
#   export BBA_DEMO_PASSWORD=<db/seeds/README.md, "Demo users">   (never written to a file)
#   LANE=8 source scripts/ux-capture/env.sh
# The ports are those scripts/e2e.sh gives lane N (N = 1 to 9; lane 0 is the historical stack).
# Optional: UX_OUT (output folder, default scripts/ux-capture/out), UX_WEB_DIR (a web/ with node_modules).
: "${LANE:?set LANE to the e2e lane whose stack is up (1 to 9)}"
[[ "$LANE" =~ ^[0-9]$ ]] || { echo "ux-capture: LANE is one digit" >&2; return 2 2>/dev/null || exit 2; }
: "${BBA_DEMO_PASSWORD:?set BBA_DEMO_PASSWORD (db/seeds/README.md, Demo users)}"
_uxdir="$(cd "$(dirname "${BASH_SOURCE[0]:-${(%):-%x}}")" && pwd)"
export UXC="$_uxdir"
export REPO="$(cd "$_uxdir/../.." && pwd)"
export UX_OUT="${UX_OUT:-$_uxdir/out}"
export PLAYWRIGHT_BROWSERS_PATH="${PLAYWRIGHT_BROWSERS_PATH:-0}" NG_CLI_ANALYTICS=false
export WEB_PORT=$((14200 + LANE)) API_PORT=$((18080 + LANE)) PG_PORT=$((54330 + LANE))
export SMTP_PORT=$((10260 + LANE)) MAIL_UI_PORT=$((18035 + LANE)) S3_PORT=$((19010 + LANE))
export PROJECT="bba-e2e-$LANE"
export BBA_PG_PORT=$PG_PORT BBA_MAILPIT_SMTP_PORT=$SMTP_PORT BBA_MAILPIT_UI_PORT=$MAIL_UI_PORT BBA_S3_PORT=$S3_PORT  # for compose, as e2e.sh
unset _uxdir
