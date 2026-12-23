#!/usr/bin/env bash
# From the laptop: build the API and the web, send them to the demo instance, run the database steps and restart.
#
#   infra/aws-demo/scripts/deploy.sh [--seed | --hold-jobs] [--allow-dirty] [--dry-run]
#
#   --seed         also load db/seeds (once; the box refuses a second time)
#   --hold-jobs    a new release on a database the story has not loaded yet: the periods' jobs stay off, as with --seed, but no seeds run
#   --allow-dirty  deploy a tree with uncommitted changes (the release name says so)
#   --dry-run      build the API and the web and the bundle in infra/aws-demo/build/, print the timings and stop before the
#                  upload: no AWS call is made (no Terraform outputs, no account check), so it needs no credentials. A dirty
#                  tree still needs --allow-dirty.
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
for a in "$@"; do
  case "$a" in
    --seed) SEED="--seed" ;;
    --hold-jobs) [ -n "$SEED" ] || SEED="--hold-jobs" ;;
    --allow-dirty) DIRTY_OK=1 ;;
    --dry-run) DRY_RUN=1 ;;
    *) echo "unknown option: $a" >&2; exit 2 ;;
  esac
done

cd "$(dirname "$0")/../../.."
[ -f infra/aws-demo/versions.tf ] && [ -d backend ] && [ -d web ] || { echo "run this from the BBA repository" >&2; exit 2; }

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
mkdir -p "$STAGE/db/seeds"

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
cp -R db/bootstrap db/migrations "$STAGE/db/"
# The seeds' README holds the demo password: it stays off the box. The repository's guard (000_guard.sql) is replaced by the
# demo's own (ADR-0022): RDS lets no one store the setting the repository's guard reads.
rsync -a --exclude README.md --exclude 000_guard.sql db/seeds/ "$STAGE/db/seeds/"
cp infra/aws-demo/seeds/000_guard.sql "$STAGE/db/seeds/000_guard.sql"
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
echo "== deployed $RELEASE: $URL"
