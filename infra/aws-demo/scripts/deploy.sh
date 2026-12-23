#!/usr/bin/env bash
# From the laptop: build the API and the web, send them to the demo instance, run the database steps and restart.
#
#   infra/aws-demo/scripts/deploy.sh [--seed | --hold-jobs] [--full] [--allow-dirty] [--dry-run [--live-commit <sha>]]
#   infra/aws-demo/scripts/deploy.sh --decide-only <from> <to>
#
#   --seed         also load db/seeds (once; the box refuses a second time)
#   --hold-jobs    a new release on a database the story has not loaded yet: the periods' jobs stay off, as with --seed, but no seeds run
#   --full         always build and send the API and run the database steps (see "Web-only release" below)
#   --allow-dirty  deploy a tree with uncommitted changes (the release name says so)
#   --dry-run      build the API and the web and the bundle in infra/aws-demo/build/, print the timings and stop before the
#                  upload: no AWS call is made (no Terraform outputs, no account check), so it needs no credentials. A dirty
#                  tree still needs --allow-dirty.
#   --live-commit  (with --dry-run only) the commit live.json would name; without it a dry run behaves as if there were no live.json
#   --decide-only  debug: print the release-kind decision for two revisions (<to> may be "worktree") and exit; builds nothing,
#                  calls nothing
#
# Web-only release: after a successful install the script writes s3://<artifacts bucket>/releases/live.json (commit, release,
# deployedAt). The next run reads it and, when nothing under backend/ or db/ changed since that commit (the version lines that
# scripts/version.py writes, in backend/build.gradle.kts and db/VERSION, do not count) and nothing under infra/aws-demo/ except
# nginx.conf, README.md and scripts/deploy.sh, it skips the jar: the bundle carries only the web (release-kind "web-only") and
# box-install.sh keeps the live app.jar, skips the database and configuration steps and does not restart the API. Any doubt (no
# live.json, a commit that is not an ancestor of HEAD, --seed, --hold-jobs, a live release that held the periods' jobs or was
# built from a dirty tree) makes it a full release. The decision is printed first: `deploy: web-only release (...)` or
# `deploy: full release (reason)`.
#
# Timing: each step prints one greppable line `deploy-time: <step> <seconds> s` (whole seconds, that step's own duration):
# preflight, build-api, build-web, bundle, upload, ssm-wait, deploy, log; then `deploy-time: total`. A failed run prints the
# step it stopped in. Parse with: grep '^deploy-time:'.
#
# Only the AWS CLI profile "bba" is used, and only in the account Terraform created the environment in.
# Overrides: BBA_JAVA_HOME (JDK 21), BBA_NODE_BIN (a Node 26 bin directory), GRADLE_USER_HOME.
set -euo pipefail

# step <slug> <title>: closes the running step (its seconds), then announces the next one.
T_START=$SECONDS
STEP_NAME="preflight"
STEP_T=$SECONDS
end_step() {
  if [ -n "$STEP_NAME" ]; then printf 'deploy-time: %-10s %4d s\n' "$STEP_NAME" $((SECONDS - STEP_T)); fi
  STEP_NAME=""
}
step() { end_step; STEP_NAME="$1"; STEP_T=$SECONDS; echo "== $2"; }
finish() { end_step; printf 'deploy-time: %-10s %4d s\n' total $((SECONDS - T_START)); }
trap finish EXIT

SEED=""
DIRTY_OK=0
DRY_RUN=0
FULL=0
LIVE_COMMIT=""
DECIDE_FROM=""
DECIDE_TO=""
while [ $# -gt 0 ]; do
  case "$1" in
    --seed) SEED="--seed" ;;
    --hold-jobs) [ -n "$SEED" ] || SEED="--hold-jobs" ;;
    --allow-dirty) DIRTY_OK=1 ;;
    --dry-run) DRY_RUN=1 ;;
    --full) FULL=1 ;;
    --live-commit)
      [ $# -ge 2 ] || { echo "--live-commit needs a commit" >&2; exit 2; }
      LIVE_COMMIT="$2"; shift ;;
    --decide-only)
      [ $# -ge 3 ] || { echo "--decide-only needs <from> <to>" >&2; exit 2; }
      DECIDE_FROM="$2"; DECIDE_TO="$3"; shift 2 ;;
    *) echo "unknown option: $1" >&2; exit 2 ;;
  esac
  shift
done
[ -z "$LIVE_COMMIT" ] || [ "$DRY_RUN" = 1 ] || { echo "--live-commit is only for --dry-run (a real deploy reads live.json)" >&2; exit 2; }

cd "$(dirname "$0")/../../.."
[ -f infra/aws-demo/versions.tf ] && [ -d backend ] && [ -d web ] || { echo "run this from the BBA repository" >&2; exit 2; }

# --- Release kind: web-only or full ---------------------------------------------------------------------------------------
# Under infra/aws-demo/ only these files can change in a web-only release: the nginx step and the script itself run for it.
# Everything else there (box-install.sh, seeds/, the Terraform files, user-data) can change what the API or the box does.
WEB_ONLY_INFRA="infra/aws-demo/nginx.conf infra/aws-demo/README.md infra/aws-demo/scripts/deploy.sh"

# file_at <rev> <path>: the file's text in a revision, or on disk when <rev> is "worktree".
file_at() { if [ "$1" = worktree ]; then cat "$2"; else git show "$1:$2"; fi; }

# norm_version <path>: stdin with the version number that scripts/version.py writes replaced by X.
norm_version() {
  case "$1" in
    backend/build.gradle.kts) python3 -I -c 'import re,sys; sys.stdout.write(re.sub(r"^(\s*version\s*=\s*\x22)[^\x22]+(\x22)", r"\1X\2", sys.stdin.read(), count=1, flags=re.M))' ;;
    db/VERSION) python3 -I -c 'import re,sys; sys.stdout.write(re.sub(r"\A\d+\.\d+\.\d+\s*\Z", "X\n", sys.stdin.read()))' ;;
    *) cat ;;
  esac
}

# version_only_change <from> <to> <path>: succeeds when the two revisions differ in that file only by the version number.
version_only_change() {
  local a b
  a="$(file_at "$1" "$3" | norm_version "$3")" || return 1
  b="$(file_at "$2" "$3" | norm_version "$3")" || return 1
  [ "$a" = "$b" ]
}

# decide_release <from> <to>: sets KIND (web-only | full) and REASON. <to> is a revision, or "worktree" for HEAD plus the
# working tree's uncommitted and untracked changes. Anything it cannot establish is a full release.
decide_release() {
  local from="$1" to="$2" head_rev files f blocked="" n=0 short
  KIND=full
  REASON=""
  head_rev="$to"
  [ "$to" != worktree ] || head_rev=HEAD
  if ! git cat-file -e "$from^{commit}" 2>/dev/null; then
    REASON="live commit $from is unknown to git"; return 0
  fi
  short="$(git rev-parse --short "$from^{commit}")"
  if ! git merge-base --is-ancestor "$from" "$head_rev" 2>/dev/null; then
    REASON="live commit $short is not an ancestor of $head_rev"; return 0
  fi
  if [ "$to" = worktree ]; then
    files="$({ git diff --no-renames --name-only "$from"; git ls-files --others --exclude-standard; } | sort -u)"
  else
    files="$(git diff --no-renames --name-only "$from" "$to")"
  fi
  while IFS= read -r f; do
    [ -n "$f" ] || continue
    case "$f" in
      backend/build.gradle.kts|db/VERSION)
        if version_only_change "$from" "$to" "$f"; then continue; fi ;;
      backend/*|db/*) ;;
      infra/aws-demo/*)
        case " $WEB_ONLY_INFRA " in *" $f "*) continue ;; esac ;;
      *) continue ;;
    esac
    n=$((n + 1))
    if [ "$n" -le 3 ]; then blocked="${blocked:+$blocked, }$f"; fi
  done <<EOF
$files
EOF
  if [ "$n" -gt 0 ]; then
    [ "$n" -le 3 ] || blocked="$blocked, +$((n - 3)) more"
    REASON="$blocked changed since $short"
    return 0
  fi
  KIND=web-only
  REASON="backend/ and db/ unchanged since $short"
}

if [ -n "$DECIDE_FROM" ]; then
  trap - EXIT
  decide_release "$DECIDE_FROM" "$DECIDE_TO"
  if [ "$KIND" = web-only ]; then echo "deploy: web-only release ($REASON)"; else echo "deploy: full release ($REASON)"; fi
  exit 0
fi

# Only the dedicated profile: environment credentials would override it.
unset AWS_ACCESS_KEY_ID AWS_SECRET_ACCESS_KEY AWS_SESSION_TOKEN AWS_PROFILE
export AWS_PROFILE=bba

# A dry run makes no AWS call and reads nothing from Terraform: it only builds and bundles.
if [ "$DRY_RUN" = 0 ]; then
  TF="terraform -chdir=infra/aws-demo"
  out() { $TF output -raw "$1"; }
  ACCOUNT="$(out account_id)"
  REGION="$(out region)"
  INSTANCE="$(out instance_id)"
  ARTIFACTS="$(out artifacts_bucket)"
  URL="$(out public_url)"
  export AWS_REGION="$REGION" AWS_DEFAULT_REGION="$REGION"

  CALLER="$(aws sts get-caller-identity --query Account --output text)"
  [ "$CALLER" = "$ACCOUNT" ] || { echo "profile bba is in account $CALLER, the environment is in $ACCOUNT: stopping" >&2; exit 1; }
fi

SHA="$(git rev-parse --short HEAD)"
if [ -n "$(git status --porcelain)" ]; then
  [ "$DIRTY_OK" = 1 ] || { echo "the working tree has uncommitted changes; commit them or pass --allow-dirty" >&2; exit 1; }
  SHA="$SHA-dirty"
fi
RELEASE="$SHA-$(date -u +%Y%m%d%H%M%S)"
STAGE="infra/aws-demo/build/$RELEASE"
mkdir -p "$STAGE"

# live.json: what is on the box now. A dry run makes no AWS call: it takes the commit from --live-commit, or has none.
LIVE_RELEASE=""
LIVE_DIRTY=0
LIVE_KIND=""
LIVE_HELD=0
if [ "$DRY_RUN" = 1 ]; then
  [ -z "$LIVE_COMMIT" ] || LIVE_RELEASE="dry-run"
else
  LIVE_JSON="$(aws s3 cp "s3://$ARTIFACTS/releases/live.json" - --only-show-errors 2>/dev/null || true)"
  PARSED="$(printf '%s' "$LIVE_JSON" | python3 -I -c 'import json,sys
d = json.load(sys.stdin)
for k in ("commit", "release", "kind"):
    print(d.get(k) or "-")
print("1" if d.get("dirty") else "0")
print("1" if d.get("jobsHeld") else "0")' 2>/dev/null || true)"
  if [ -n "$PARSED" ]; then
    {
      read -r LIVE_COMMIT; read -r LIVE_RELEASE; read -r LIVE_KIND; read -r LIVE_DIRTY; read -r LIVE_HELD
    } <<DOC
$PARSED
DOC
    [ "$LIVE_COMMIT" != "-" ] || LIVE_COMMIT=""
    [ "$LIVE_RELEASE" != "-" ] || LIVE_RELEASE=""
  fi
fi

# The release kind, decided before anything is built.
DECIDE_TO=HEAD
case "$SHA" in *-dirty) DECIDE_TO=worktree ;; esac
if [ "$FULL" = 1 ]; then
  KIND=full; REASON="--full"
elif [ -n "$SEED" ]; then
  KIND=full; REASON="$SEED: the database steps and the jobs' setting belong to a full release"
elif [ -z "$LIVE_COMMIT" ] || [ -z "$LIVE_RELEASE" ]; then
  KIND=full; REASON="no live.json"
elif [ "$LIVE_HELD" = 1 ]; then
  KIND=full; REASON="the live release holds the periods' jobs; a full release turns them on"
elif [ "$LIVE_DIRTY" = 1 ] && [ "$LIVE_KIND" != web-only ]; then
  KIND=full; REASON="the live jar was built from a dirty tree"
else
  decide_release "$LIVE_COMMIT" "$DECIDE_TO"
fi
if [ "$KIND" = web-only ]; then echo "deploy: web-only release ($REASON)"; else echo "deploy: full release ($REASON)"; fi

if [ "$KIND" = web-only ]; then
  # Closes the preflight step; the API is neither built nor sent, so its step is reported as skipped.
  end_step
  printf 'deploy-time: %-10s %4d s (skipped: web-only)\n' build-api 0
else
  step build-api "build the API"
  JAVA_HOME_DIR="${BBA_JAVA_HOME:-/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home}"
  (
    cd backend
    export GRADLE_USER_HOME="${GRADLE_USER_HOME:-$PWD/.gradle-user-home}"
    ./gradlew --offline -Dorg.gradle.java.installations.paths="$JAVA_HOME_DIR" :app:bootJar
  )
  # The jar of the version just built, never the first one in the directory: an older build left there would be sent instead.
  BACKEND_VERSION="$(sed -n 's/^[[:space:]]*version = "\(.*\)"[[:space:]]*$/\1/p' backend/build.gradle.kts | head -n 1)"
  JAR="backend/app/build/libs/app-$BACKEND_VERSION.jar"
  [ -n "$BACKEND_VERSION" ] && [ -f "$JAR" ] || { echo "no boot jar $JAR (version of backend/build.gradle.kts) after the build" >&2; exit 1; }
  cp "$JAR" "$STAGE/app.jar"
fi

step build-web "build the web"
NODE_BIN="${BBA_NODE_BIN:-$HOME/.nvm/versions/node/v26.13.1/bin}"
(
  cd web
  export PATH="$NODE_BIN:$PATH" NG_CLI_ANALYTICS=false
  [ -d node_modules ] || npm ci
  npm run build
)
cp -R web/dist/web/browser "$STAGE/web"

step bundle "bundle"
if [ "$KIND" = full ]; then
  mkdir -p "$STAGE/db/seeds"
  cp -R db/bootstrap db/migrations "$STAGE/db/"
  # The seeds' README holds the demo password: it stays off the box. The repository's guard (000_guard.sql) is replaced by the
  # demo's own (ADR-0022): RDS lets no one store the setting the repository's guard reads.
  rsync -a --exclude README.md --exclude 000_guard.sql db/seeds/ "$STAGE/db/seeds/"
  cp infra/aws-demo/seeds/000_guard.sql "$STAGE/db/seeds/000_guard.sql"
fi
# What box-install.sh reads: a web-only bundle has no jar and no db/; it keeps the jar of the release named in live-release.
echo "$KIND" > "$STAGE/release-kind"
if [ "$KIND" = web-only ]; then echo "$LIVE_RELEASE" > "$STAGE/live-release"; fi
cp infra/aws-demo/scripts/box-install.sh "$STAGE/box-install.sh"
cp infra/aws-demo/nginx.conf "$STAGE/nginx.conf"
# COPYFILE_DISABLE: macOS tar would add a "._name" metadata file beside every file, and Flyway rejects "._V...sql".
COPYFILE_DISABLE=1 tar --exclude='._*' -czf "infra/aws-demo/build/$RELEASE.tgz" -C "$STAGE" .

if [ "$DRY_RUN" = 1 ]; then
  end_step
  echo "dry run: bundle infra/aws-demo/build/$RELEASE.tgz ($(du -h "infra/aws-demo/build/$RELEASE.tgz" | cut -f1)); stopping before the upload"
  exit 0
fi

step upload "upload the bundle"
aws s3 cp "infra/aws-demo/build/$RELEASE.tgz" "s3://$ARTIFACTS/releases/$RELEASE.tgz" --only-show-errors

step ssm-wait "wait for the instance to be reachable through SSM"
for i in $(seq 1 60); do
  PING="$(aws ssm describe-instance-information --filters "Key=InstanceIds,Values=$INSTANCE" --query 'InstanceInformationList[0].PingStatus' --output text 2>/dev/null || true)"
  [ "$PING" = "Online" ] && break
  sleep 10
done
[ "$PING" = "Online" ] || { echo "the instance is not online in SSM yet; try again in a few minutes" >&2; exit 1; }

step deploy "deploy $RELEASE"
CMD="set -euo pipefail; mkdir -p /opt/bba/releases/$RELEASE; aws s3 cp s3://$ARTIFACTS/releases/$RELEASE.tgz /opt/bba/releases/$RELEASE.tgz --region $REGION --only-show-errors; tar -xzf /opt/bba/releases/$RELEASE.tgz -C /opt/bba/releases/$RELEASE; bash /opt/bba/releases/$RELEASE/box-install.sh $RELEASE $SEED"
PARAMS="infra/aws-demo/build/$RELEASE.params.json"
python3 -I -c 'import json,sys; print(json.dumps({"commands":[sys.argv[1]],"executionTimeout":["3000"]}))' "$CMD" > "$PARAMS"
CMD_ID="$(aws ssm send-command --instance-ids "$INSTANCE" --document-name AWS-RunShellScript \
  --parameters "file://$PARAMS" --timeout-seconds 3000 --query Command.CommandId --output text)"

STATUS="InProgress"
while [ "$STATUS" = "InProgress" ] || [ "$STATUS" = "Pending" ] || [ "$STATUS" = "Delayed" ]; do
  sleep 8
  STATUS="$(aws ssm get-command-invocation --command-id "$CMD_ID" --instance-id "$INSTANCE" --query Status --output text 2>/dev/null || echo Pending)"
  echo "   $STATUS"
done

# SSM truncates long output: the box uploaded its full log.
step log "log of the run"
aws s3 cp "s3://$ARTIFACTS/logs/deploy-$RELEASE.log" - --only-show-errors || echo "(no log was uploaded)"
[ "$STATUS" = "Success" ] || { echo "deploy $RELEASE: $STATUS" >&2; exit 1; }

# Only after a successful install: the next run compares its tree with this commit. "dirty" and "jobsHeld" are written only
# when true; "kind" says whether this release's jar was built here or kept (a kept jar is as clean as the one before it).
step live "record the live release"
DIRTY_FLAG=0
case "$SHA" in *-dirty) DIRTY_FLAG=1 ;; esac
HELD_FLAG=0
[ -z "$SEED" ] || HELD_FLAG=1
python3 -I -c 'import json,sys,datetime
commit, release, kind, dirty, held = sys.argv[1:6]
d = {"commit": commit, "release": release, "deployedAt": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"), "kind": kind}
if dirty == "1": d["dirty"] = True
if held == "1": d["jobsHeld"] = True
print(json.dumps(d, indent=2))' "$(git rev-parse HEAD)" "$RELEASE" "$KIND" "$DIRTY_FLAG" "$HELD_FLAG" \
  | aws s3 cp - "s3://$ARTIFACTS/releases/live.json" --only-show-errors \
  || echo "warning: live.json was not written; the next deploy will be a full release" >&2
echo "== deployed $RELEASE: $URL"
