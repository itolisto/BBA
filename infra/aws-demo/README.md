# BBA CORE demo environment on AWS

One EC2 instance (nginx + the API + Mailpit) and one RDS PostgreSQL 18, in a dedicated AWS account. The address is **HTTPS
through CloudFront** (`https://<id>.cloudfront.net`, ADR-0022 amendment 1); until the cutover below the Elastic IP still answers
on **plain HTTP** too. For demos only: the leg from CloudFront to the box is plain HTTP (restricted, see "HTTPS"), and the demo
password is in this repository. About **US$30 a month** while it exists, CloudFront expected at US$0 (`terraform destroy` stops
the bill).

```
browser ── https://<id>.cloudfront.net ──► CloudFront ── http, X-Origin-Verify ──┐
browser ── http://<elastic-ip>  (trial phase only) ──────────────────────────────┤
                                                                  nginx ◄────────┘ ──► /   the Angular build (/opt/bba/current/web)
                                                                                   └──► /api/  the API on 127.0.0.1:8080 (systemd bba-api, profiles dev,awsdemo)
API ──► RDS PostgreSQL 18 (private, TLS)      API ──► S3 files bucket (instance role, presigned links)
API ──► Mailpit 127.0.0.1:1025 (the invitation and password emails land here; nothing leaves the box)
```

Why `dev` is one of the profiles: the demo records sales, and the simulated FEL certifier only runs under `dev`/`test`
(BR-INT-006); every local-only value of `application-dev.yml` is overridden by `/etc/bba/application-awsdemo.yml`.

## Prerequisites

1. A **dedicated AWS account** and an IAM user with an access key. This machine's default profile belongs to another project
   and is never used here.
2. `aws configure --profile bba` (region `us-east-1`). Check: `aws sts get-caller-identity --profile bba`.
3. `terraform`, the AWS CLI with `session-manager-plugin`, Docker (for the local rehearsal only), JDK 21 and Node 26.13.1
   (see `deploy.sh` for the overrides `BBA_JAVA_HOME` and `BBA_NODE_BIN`).

## Create it

```sh
cd infra/aws-demo
terraform init
terraform plan  -var account_id=<12-digit id of the BBA account>
terraform apply -var account_id=<12-digit id of the BBA account>
```

`account_id` is also checked by the provider (`allowed_account_ids`), so a wrong profile fails before anything is created.
To narrow who may reach the web in the trial phase: `-var 'allowed_cidrs=["203.0.113.0/24"]'`. `cloudfront_cutover` defaults to
`true` since the cutover (2026-12-23), so a plain apply keeps the IP closed; only `-var cloudfront_cutover=false` (the rollback)
reopens it.

## Deploy and load

```sh
infra/aws-demo/scripts/deploy.sh --seed        # first time: build, bootstrap the database, migrate, seed, start (periods' jobs held)
infra/aws-demo/scripts/deploy.sh               # later: a new build, migrations only, restart (periods' jobs on)
infra/aws-demo/scripts/deploy.sh --hold-jobs    # a corrected release before the story is loaded: jobs held as with --seed, no seeds
infra/aws-demo/scripts/deploy.sh --full         # always build the jar and run the database steps, even if only the web changed
infra/aws-demo/scripts/deploy.sh --dry-run      # builds and bundles only, prints `deploy-time:` lines per step, no AWS call, no upload
```

The deploy builds the jar and the web on your machine, uploads a bundle to the artifacts bucket and runs
`scripts/box-install.sh` on the instance through SSM (no SSH port). The instance role can write that bucket, so the box
checks the bundle against the SHA-256 the SSM command carries before extracting it. The full log of each run is printed at the end and kept
in `s3://<artifacts bucket>/logs/` (do not rely on the script's exit code through a pipe: read the log). The database steps use
the repository's own files: `db/bootstrap/010-roles.sh` (once, as the RDS master user), Flyway as `bba_owner`, then
`db/seeds/*.sql` (once, on an empty database).

**Web-only release.** After each successful install `deploy.sh` writes a record on **your machine only**,
`live.json` in the gitignored `.state` folder of `infra/aws-demo` (the commit, the release, the time and the SHA-256 of the jar the release runs). It
is not kept in S3 because the instance role can write anywhere in the artifacts bucket, so a record there could be rewritten from
the box to make a deploy skip new backend code. The next run compares `backend/` and `db/` with that commit (the version lines
`scripts/version.py` writes do not count) and, when they are unchanged, skips the jar: the bundle carries only the web and the
jar's hash, and `box-install.sh` checks the live `app.jar` against that hash, keeps it, skips the database and configuration
steps and does not restart the API (`deploy: web-only release (...)` is printed first; `--full`, `--seed` and `--hold-jobs` force
a full release, and so does any doubt). Caveats: after a web-only release the API keeps reporting the previous version (its jar
is unchanged) until the next full release, and the web shows its own; a deploy from another machine, or after the record was
deleted, has no local record and is full. The first deploy after this was added is full.

Two things differ from the local stack, both recorded in ADR-0022: RDS lets no one store the `bba.allow_seeds` setting the
repository's seed guard reads, so the bundle carries `seeds/000_guard.sql` of this directory **in place of**
`db/seeds/000_guard.sql`, and the bootstrap's last step marks the database with the comment `bba-demo: seeds allowed`, which
the owner role that runs the seeds could set itself (accepted for this one demo database). The seeds' `README.md` (it holds the
demo password) is not sent to the box.

Then the demo story, from your machine (the story goes through the API, as the demo users):

```sh
read -rs BBA_DEMO_PASSWORD; export BBA_DEMO_PASSWORD     # in your own terminal; the password is in db/seeds/README.md, "Demo users"
BBA_API=https://<id>.cloudfront.net/api/v1 BBA_WEB_ORIGIN=https://<id>.cloudfront.net python3 -I scripts/demo-data.py
```

(`terraform output -raw cloudfront_url` is the address; before the first apply of `cloudfront.tf`, or on a rollback, use
`http://<elastic-ip>` for both.) The story's calls must carry the web origin because the API refuses a write from any origin it was
not told about (`allowed-origins`): both are in the list during the trial phase, only the CloudFront one after the cutover.

It runs once on a fresh database (a second run adds a second story) and only in July to December 2026.

If the release has to be replaced after the seeds and before the story (a wrong jar, a fix), deploy it with `--hold-jobs`: a plain
deploy turns the jobs on, and the start-up pass would close months by force on the bare seeds.

Then deploy once more without `--seed`: it turns the periods' jobs on (the nightly forced close and the warning emails,
UC-PER-003 A3 and A4). The seeding deploy holds them, so its start does not close the bare seeds' months by force before the
story posts its history; the story closes the months before the previous one by a person (ADR-0023 amendment 2, point 5, and
amendment 3).

## Use it

- The web: `terraform output public_url` (the CloudFront URL after the cutover, the IP's before). Sign in as the demo users of `docs/demo/manual-demo.md`.
- Mailpit (invitations, password links), through SSM:
  `aws ssm start-session --profile bba --target <instance_id> --document-name AWS-StartPortForwardingSession --parameters 'portNumber=8025,localPortNumber=18025'`,
  then <http://localhost:18025>.
- A shell on the instance: `aws ssm start-session --profile bba --target <instance_id>`; the API's log is `journalctl -u bba-api`.

## Start over / tear down

- Reload the story from scratch: recreate the database (`terraform apply -replace=aws_db_instance.main`, then
  then `deploy.sh --seed`, `demo-data.py` and a plain `deploy.sh`; the bootstrap and the seeds run again on the empty database).
- Everything: `terraform destroy -var account_id=...` (the buckets are emptied by Terraform).

## HTTPS through CloudFront (ADR-0022 amendment 1)

`cloudfront.tf` puts one distribution in front of the box, on CloudFront's own certificate (no domain). Its origin is the Elastic
IP's DNS name over **plain HTTP, port 80** (the box has no certificate), so that leg is protected by who can reach it and by a secret:

- After the cutover the security group accepts port 80 only from the AWS-managed prefix list
  `com.amazonaws.global.cloudfront.origin-facing`, and nginx answers 403 to a request without the secret header `X-Origin-Verify`
  (a random value in SSM, `/bba-demo/cloudfront/origin_secret`, that CloudFront sends; it is never in git, and nginx reads it
  from a root-only file `box-install.sh` writes into `/etc/nginx/bba-origin/`). Other CloudFront customers' distributions use the
  same addresses, which is why the secret is needed. The box's own `127.0.0.1` requests need none (the deploy's health check).
- What is cached: only `*.js` and `*.css` (nginx marks the hashed names `immutable`, a year). The pages, `/i18n` and `/api/*`
  never are: a cached `index.html` on a deep route would name chunks a deploy removed. No custom error pages (they would rewrite
  the API's own 403 and 404).
- The client address (the sign-in lock is per address, BR-AUTH-003): nginx takes the right-most `X-Forwarded-For` entry, the viewer
  CloudFront saw, **only** on a request that carries the right secret; anyone else's address is the connection's own, whatever
  header they send. The API's trusted proxy stays `127.0.0.1`.
- A request that runs longer than **60 s** fails at CloudFront (504), though nginx waits 120 s.

**Two phases, one variable, `cloudfront_cutover`** (default `true` since the cutover of 2026-12-23; `false` until then):

| | trial (`false`) | cutover (`true`) |
|---|---|---|
| port 80 of the box | `allowed_cidrs` (as before) | CloudFront's prefix list only |
| nginx without the secret | serves, logs `origin_ok=0` | 403 (except from `127.0.0.1`) |
| API `allowed-origins` | `http://<ip>` and the CloudFront URL | the CloudFront URL |
| session cookies | not `Secure` | `Secure` |
| mail links (`web-base-url`) | `http://<ip>` | the CloudFront URL |
| `terraform output public_url` | `http://<ip>` | the CloudFront URL |

The API's settings are written only by a **full release**, so each change of the variable is: `terraform apply`, then
`scripts/deploy.sh --full`. A web-only release notices (the box records the mode it configured the API with in
`/etc/bba/web-mode`) and stops with "deploy with --full". A deploy made before the first apply of `cloudfront.tf` works as it did
(the new SSM parameters read as absent: no secret, nothing enforced).

**Rollback** from the cutover: `terraform apply -var cloudfront_cutover=false` (the security group reopens to
`allowed_cidrs`), `deploy.sh --full`. The web is back on `http://<ip>` and CloudFront remains, harmless. **But since B-074 the web
needs a secure context:** on `http://<ip>` every create page goes blank again unless the fallbacks are restored first
(`git revert` of the commit that removed them, `git log --grep B-074`), deployed in the same release. Between the apply and the
deploy the API still sets `Secure` cookies: sign in through the CloudFront URL meanwhile. To remove CloudFront altogether, delete
`cloudfront.tf` and the references to it in `secrets.tf`, `storage.tf` and `outputs.tf`.

Test nginx's part locally (Docker only, no AWS): `infra/aws-demo/scripts/test-nginx.sh`.

### Stage 2 checklist (the first apply, then the cutover)

1. `terraform plan` shows only additions (the distribution, the secret, two SSM parameters, one SSM SecureString, the S3 CORS
   rule changed in place, new outputs); `public_url` and the security group do not change. Then `apply`: **the first apply is also
   the answer to "does this account's Free plan allow a distribution"** (`docs/decisions/pending.md`); if it is refused, stop
   and revert. A distribution takes 5 to 15 minutes to deploy.
2. `deploy.sh --full` (a web-only release would stop: the mode changed). This is the first real run of step 5 and of the box's
   self-check (`bash -n` and the Docker test are all that ran before): read the log, and `ls -l /etc/nginx/bba-origin` on the box
   (a root-only directory, `secret.map` and `enforce.map` mode 600). Its log must say `web mode: cutover=false origin=https://...`
   and, for the box's own address, `without the secret HTTP 200, with it HTTP 200`.
3. Over `https://<id>.cloudfront.net` (the trial phase, so the IP still works for comparison), check:
   - sign in, create a record, edit one with a `PUT` that sends `If-Match` (a stale one is refused 412), download a CSV, upload an
     item photo (the presigned `PUT` to S3 needs the new CORS origin), no browser-console error and **no mixed content** (nothing
     requests `http://`: the network tab, and a search of the built `web/` for `http://` other than XML namespaces);
   - five wrong passwords lock only the tester's address (BR-AUTH-003): `journalctl -u bba-api` shows the viewer's real address, not
     CloudFront's and not `127.0.0.1`, and a colleague on another address is not locked; the nginx access log
     (`/var/log/nginx/access.log`) shows it as the first field and `origin_ok=1`; repeat from an IPv6 viewer if there is one;
   - a `401` or `404` on an `/api` GET in one session is not served to another session from the cache (`x-cache: Miss from
     cloudfront` on every `/api` response, never `Hit`); `curl -sI https://<id>.cloudfront.net/<hashed>.js` is a `Hit` on the
     second request, `index.html` and `/i18n/...` are not;
   - responses arrive compressed (`curl -sI -H 'Accept-Encoding: gzip' ...` shows `content-encoding: gzip` for a script, `/api`
     JSON and `index.html`; compression is nginx's, because CloudFront compresses only what it caches);
   - after a deploy, `/i18n/...` is fresh (the new screens show text, not keys) and a deep route reloads without a blank screen;
   - `http://<id>.cloudfront.net` redirects to HTTPS; a call that takes over 60 s ends in a 504 at the edge (the known limit), so
     note any screen that waits that long (a report or export that is not a job).
4. **Before the cutover:** the security group's rule quota. The prefix list counts as its maximum number of entries (55 or more
   at the time of writing) against the group's rules per direction (60 by default), so the group has little room beside it:
   check `aws ec2 describe-managed-prefix-lists` (its `MaxEntries`) and Service Quotas "Inbound or outbound rules per security
   group" (`bba` profile; read-only calls) and ask for an increase first if it does not fit. Terraform's apply of the cutover fails
   on the quota otherwise, after having removed the IP rule, so look first.
5. **Cutover:** `terraform apply -var cloudfront_cutover=true` (with the other variables), then `deploy.sh --full` at once. Check:
   `curl -m 10 http://<ip>/` times out (the group is closed), the CloudFront URL works, sign-in sets a `Secure` cookie, the box's
   own check in the deploy log says `without the secret HTTP 403, with it HTTP 200`.
6. The `http://<ip>` bookmarks stop working: announce the HTTPS address. (Done 2026-12-23, with B-074: the web's plain-HTTP
   fallbacks are gone, so the app now needs HTTPS.)
7. Rollback is above. Rotating the secret: in the trial phase (`terraform apply -replace=random_password.origin_verify`, then
   `deploy.sh`; a cutover box refuses CloudFront between the apply and the deploy).

## What this deliberately is not

The production topology is in `docs/architecture/arquitectura-tecnica.md` (CloudFront with WAF, ALB, Multi-AZ, SES, real FEL). This is not
that. Its TLS ends at CloudFront and the last leg is plain HTTP; it has no Redis (no code uses it), no high availability and no
real email or tax certification.
