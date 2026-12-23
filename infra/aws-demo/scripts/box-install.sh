#!/usr/bin/env bash
# Runs ON the instance, as root, from the unpacked release: scripts/deploy.sh sends it through SSM.
#
#   box-install.sh <release> [--seed | --hold-jobs]
#
# Order: database first (bootstrap once, migrate, seed once), then the release is switched and the API restarted, so a
# failed migration leaves the previous release running. Every secret comes from SSM Parameter Store into the environment
# of this script and is passed to containers by name (-e NAME), never as a command-line value.
#
# A web-only bundle (the file release-kind says "web-only"; deploy.sh decides it, see its header) carries no jar and no db/: this
# script copies the live release's app.jar forward, runs only the nginx step, switches the release and does NOT restart the API.
# The bootstrap, migrate, seeds and configuration steps (1 to 4) are skipped: nothing they read has changed.
set -euo pipefail

RELEASE="${1:?usage: box-install.sh <release> [--seed]}"
SEED="${2:-}"
REL="/opt/bba/releases/$RELEASE"
LOG="/var/log/bba/deploy-$RELEASE.log"
exec > >(tee -a "$LOG") 2>&1

TOKEN="$(curl -fsS -X PUT http://169.254.169.254/latest/api/token -H 'X-aws-ec2-metadata-token-ttl-seconds: 60')"
REGION="$(curl -fsS -H "X-aws-ec2-metadata-token: $TOKEN" http://169.254.169.254/latest/meta-data/placement/region)"
export AWS_DEFAULT_REGION="$REGION"

param() { aws ssm get-parameter --name "/bba-demo/$1" --with-decryption --query Parameter.Value --output text; }

ARTIFACTS="$(param config/artifacts_bucket)"
upload_log() { aws s3 cp "$LOG" "s3://$ARTIFACTS/logs/deploy-$RELEASE.log" --only-show-errors || true; }
trap upload_log EXIT

echo "== deploy $RELEASE ($(date -u +%FT%TZ))"
cloud-init status --wait >/dev/null 2>&1 || true
[ -f /var/lib/bba/first-boot-done ] || { echo "the first boot did not finish: see /var/log/bba-user-data.log"; exit 1; }

WEB_ONLY=0
[ "$(cat "$REL/release-kind" 2>/dev/null || echo full)" != "web-only" ] || WEB_ONLY=1

if [ "$WEB_ONLY" = 1 ]; then
  echo "== web-only release: the live release's jar is kept"
  [ -z "$SEED" ] || { echo "STOP: a web-only release takes no $SEED (deploy.sh makes those releases full)"; exit 1; }
  LIVE_RELEASE="$(cat "$REL/live-release")"
  LIVE_SHA256="$(cat "$REL/live-jar-sha256")"
  LIVE_DIR="$(readlink -f /opt/bba/current || true)"
  # The release the laptop recorded must still be the one served: after a deploy that failed half-way, or one made by hand, the
  # jar here may not be the one the web release was decided against. Nothing is changed before these checks.
  if [ "$LIVE_DIR" != "/opt/bba/releases/$LIVE_RELEASE" ] || [ ! -f "$LIVE_DIR/app.jar" ]; then
    echo "STOP: the release served is '$LIVE_DIR', not /opt/bba/releases/$LIVE_RELEASE (or it has no app.jar): deploy with --full."
    exit 1
  fi
  # The jar served must be the one the laptop recorded: its hash comes in the bundle, from the laptop's own record (S3 holds none).
  case "$LIVE_SHA256" in *[!0-9a-f]*|"") echo "STOP: the bundle has no valid live-jar-sha256: deploy with --full."; exit 1 ;; esac
  [ "${#LIVE_SHA256}" = 64 ] || { echo "STOP: the bundle has no valid live-jar-sha256: deploy with --full."; exit 1; }
  ACTUAL_SHA256="$(sha256sum "$LIVE_DIR/app.jar" | cut -d' ' -f1)"
  if [ "$ACTUAL_SHA256" != "$LIVE_SHA256" ]; then
    echo "STOP: $LIVE_DIR/app.jar has SHA-256 $ACTUAL_SHA256, not the recorded $LIVE_SHA256: deploy with --full."
    exit 1
  fi
  # A copy, not a link: the running API keeps its own file open, and the next restart finds this release complete.
  cp -p "$LIVE_DIR/app.jar" "$REL/app.jar"
  cmp -s "$LIVE_DIR/app.jar" "$REL/app.jar" || { echo "STOP: the copy of $LIVE_DIR/app.jar differs from it"; exit 1; }
  echo "app.jar copied from $LIVE_RELEASE"
fi

# Steps 1 to 4 (database and configuration) belong to a full release. The block is not indented, so that the heredocs in step 4
# keep their terminators in the first column.
if [ "$WEB_ONLY" = 0 ]; then
RDS_HOST="$(param config/rds_host)"
FILES_BUCKET="$(param config/files_bucket)"
PUBLIC_IP="$(param config/public_ip)"
MASTER_PW="$(param db/master_password)"
OWNER_PW="$(param db/owner_password)"
APP_PW="$(param db/app_password)"

PG_IMAGE="postgres:18-alpine"
FLYWAY_IMAGE="flyway/flyway:11-alpine"

# psql as the RDS master user, for checks (no tenant data is touched).
master_psql() {
  PGPASSWORD="$MASTER_PW" docker run --rm -e PGPASSWORD \
    -e PGHOST="$RDS_HOST" -e PGSSLMODE=require -e PGDATABASE=bba -e PGUSER=bba_master \
    "$PG_IMAGE" psql -v ON_ERROR_STOP=1 -X -At -c "$1"
}

echo "== 1. bootstrap (roles, ownership, timeouts), once"
# "Done" is the demo mark, set below only after the repository's script exited 0: that script is not transactional, so a
# run that stopped half-way (roles created, no mark) is never mistaken for a finished one.
DEMO_MARK="bba-demo: seeds allowed"
MARKED="$(master_psql "SELECT count(*) FROM pg_database WHERE datname = 'bba' AND shobj_description(oid, 'pg_database') = '$DEMO_MARK'")"
ROLES="$(master_psql "SELECT count(*) FROM pg_roles WHERE rolname IN ('bba_owner', 'bba_app')")"
if [ "$MARKED" = "1" ]; then
  echo "bootstrap already done (the database carries the demo mark): skipped"
elif [ "$ROLES" = "0" ]; then
  # The repository's own script, unchanged here. As a non-superuser it makes the master a member of bba_owner and does not store
  # bba.allow_seeds (RDS allows no one to). BBA_ALLOW_SEEDS stays off: the demo's mark is the comment below, not that setting.
  PGPASSWORD="$MASTER_PW" BBA_OWNER_PASSWORD="$OWNER_PW" BBA_APP_PASSWORD="$APP_PW" \
    docker run --rm -v "$REL/db/bootstrap:/bootstrap:ro" \
    -e PGPASSWORD -e BBA_OWNER_PASSWORD -e BBA_APP_PASSWORD \
    -e PGHOST="$RDS_HOST" -e PGSSLMODE=require \
    -e POSTGRES_USER=bba_master -e POSTGRES_DB=bba \
    "$PG_IMAGE" sh /bootstrap/010-roles.sh
  PGPASSWORD="$OWNER_PW" docker run --rm -e PGPASSWORD \
    -e PGHOST="$RDS_HOST" -e PGSSLMODE=require -e PGDATABASE=bba -e PGUSER=bba_owner \
    "$PG_IMAGE" psql -v ON_ERROR_STOP=1 -X -q -c "COMMENT ON DATABASE bba IS '$DEMO_MARK'"
  echo "bootstrap done; the database is marked '$DEMO_MARK'"
else
  echo "STOP: bba_owner or bba_app exists but the database does not carry the demo mark: a bootstrap stopped half-way."
  echo "Nothing is changed. Look at the log of that run before anything else (deploy logs are in s3://$ARTIFACTS/logs/)."
  exit 1
fi

echo "== 2. migrate (Flyway as bba_owner)"
FLYWAY_URL="jdbc:postgresql://$RDS_HOST:5432/bba?sslmode=require" FLYWAY_USER=bba_owner FLYWAY_PASSWORD="$OWNER_PW" \
  docker run --rm -v "$REL/db/migrations:/flyway/sql:ro" \
  -e FLYWAY_URL -e FLYWAY_USER -e FLYWAY_PASSWORD \
  "$FLYWAY_IMAGE" -locations=filesystem:/flyway/sql -validateMigrationNaming=true -cleanDisabled=true migrate

echo "== 3. seeds"
if [ "$SEED" = "--seed" ]; then
  # auth_identity is platform-level data outside RLS, so the owner can count it without a tenant bound.
  IDENTITIES="$(PGPASSWORD="$OWNER_PW" docker run --rm -e PGPASSWORD -e PGHOST="$RDS_HOST" -e PGSSLMODE=require -e PGDATABASE=bba -e PGUSER=bba_owner \
    "$PG_IMAGE" psql -v ON_ERROR_STOP=1 -X -At -c "SELECT count(*) FROM auth_identity")"
  if [ "$IDENTITIES" != "0" ]; then
    echo "STOP: the database already has users ($IDENTITIES identities): the seeds run once, on an empty database. To start over, recreate the database."
    exit 1
  fi
  PGPASSWORD="$OWNER_PW" docker run --rm -v "$REL/db/seeds:/seeds:ro" -w /seeds \
    -e PGPASSWORD -e PGHOST="$RDS_HOST" -e PGSSLMODE=require -e PGDATABASE=bba -e PGUSER=bba_owner \
    --entrypoint /bin/sh "$PG_IMAGE" -c 'set -eu; for f in /seeds/*.sql; do echo "seed: $f"; psql -v ON_ERROR_STOP=1 -q -f "$f"; done'
else
  echo "not asked (--seed): skipped"
fi

echo "== 4. configuration"
# The periods' jobs (the forced close and the warning emails, UC-PER-003 A3, A4; ADR-0023 amendment 2, point 5) run on the demo, as
# in production. Only the seeding deploy holds them: its API starts before scripts/demo-data.py posts the year's history, and the
# start-up pass would close January to two months back by force on the bare seeds. The story closes those months by a person; the
# next plain deploy turns the jobs on. Any deploy without --seed or --hold-jobs writes true, so a forgotten step never leaves
# them off. --hold-jobs (no seeds) is for a release put on a database whose story is not loaded yet.
PERIOD_JOBS=true
if [ "$SEED" = "--seed" ] || [ "$SEED" = "--hold-jobs" ]; then PERIOD_JOBS=false; fi
if [ ! -f /etc/bba/jwt.pem ]; then
  openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:3072 -out /etc/bba/jwt.pem
fi
chown root:bba /etc/bba/jwt.pem
chmod 640 /etc/bba/jwt.pem

umask 027
cat > /etc/bba/api.env <<ENV
SPRING_PROFILES_ACTIVE=dev,awsdemo
BBA_DB_URL=jdbc:postgresql://$RDS_HOST:5432/bba?sslmode=require
BBA_DB_USER=bba_app
BBA_DB_PASSWORD=$APP_PW
ENV

# The "dev" profile keeps the simulated FEL certifier legal (BR-INT-006); this file overrides every local-only value of
# application-dev.yml (Mailpit's port, the MinIO stand-in, the open OpenAPI path, the ephemeral key, plain-HTTP cookies).
{
  cat <<YAML
spring:
  mail:
    host: 127.0.0.1
    port: 1025
springdoc:
  api-docs:
    enabled: false
bba:
  http:
    allowed-origins: http://$PUBLIC_IP
    secure-cookies: false
    trusted-proxies: 127.0.0.1,::1
    open-paths: []
  mail:
    from: "BBA CORE <no-reply@bba.demo>"
    web-base-url: http://$PUBLIC_IP
  periods:
    jobs:
      enabled: $PERIOD_JOBS
  fel:
    simulated:
      store: /var/lib/bba/fel/dtes.log
  storage:
    bucket: $FILES_BUCKET
    region: $REGION
    endpoint: ""
    access-key: ""
    secret-key: ""
    create-bucket: false
  auth:
    jwt:
      ephemeral-key: false
      private-key: |
YAML
  sed 's/^/        /' /etc/bba/jwt.pem
} > /etc/bba/application-awsdemo.yml
chown root:bba /etc/bba/api.env /etc/bba/application-awsdemo.yml
chmod 640 /etc/bba/api.env /etc/bba/application-awsdemo.yml

else
  echo "== 1-4. bootstrap, migrate, seeds, configuration: skipped (web-only release)"
fi

echo "== 5. nginx configuration (infra/aws-demo/nginx.conf)"
# Checked before it replaces the running one, so a bad file stops the deploy with the previous release still served.
install -m 644 "$REL/nginx.conf" /etc/nginx/nginx.conf.next
if cmp -s /etc/nginx/nginx.conf.next /etc/nginx/nginx.conf; then
  rm /etc/nginx/nginx.conf.next
  echo "unchanged"
else
  nginx -t -c /etc/nginx/nginx.conf.next
  mv /etc/nginx/nginx.conf.next /etc/nginx/nginx.conf
  systemctl reload nginx
  echo "updated and reloaded"
fi

echo "== 6. switch the release and restart the API"
ln -sfn "$REL" /opt/bba/current
if [ "$WEB_ONLY" = 1 ]; then
  echo "web-only: jar kept, no restart"
else
  systemctl restart bba-api
fi

for i in $(seq 1 60); do
  CODE="$(curl -s -o /dev/null -w '%{http_code}' http://127.0.0.1:8080/api/v1/ || true)"
  [ "$CODE" != "000" ] && break
  sleep 3
done
echo "API answered HTTP $CODE (any answer means it is up)"
[ "$CODE" != "000" ] || { journalctl -u bba-api --no-pager -n 60; echo "STOP: the API did not start"; exit 1; }
echo "web through nginx: HTTP $(curl -s -o /dev/null -w '%{http_code}' http://127.0.0.1/)"
echo "== done $RELEASE"
