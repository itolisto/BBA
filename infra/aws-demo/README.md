# BBA CORE demo environment on AWS

One EC2 instance (nginx + the API + Mailpit) and one RDS PostgreSQL 18, in a dedicated AWS account, over **plain HTTP on an
Elastic IP**. For demos only: passwords cross the network in clear and the demo password is in this repository. About
**US$30 a month** while it exists (`terraform destroy` stops the bill).

```
browser ── http://<elastic-ip> ──► nginx ──► /        the Angular build (/opt/bba/current/web)
                                        └──► /api/    the API on 127.0.0.1:8080 (systemd bba-api, profiles dev,awsdemo)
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
To narrow who may reach the web: `-var 'allowed_cidrs=["203.0.113.0/24"]'`.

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
BBA_API=http://<elastic-ip>/api/v1 BBA_WEB_ORIGIN=http://<elastic-ip> python3 -I scripts/demo-data.py
```

It runs once on a fresh database (a second run adds a second story) and only in July to December 2026.

If the release has to be replaced after the seeds and before the story (a wrong jar, a fix), deploy it with `--hold-jobs`: a plain
deploy turns the jobs on, and the start-up pass would close months by force on the bare seeds.

Then deploy once more without `--seed`: it turns the periods' jobs on (the nightly forced close and the warning emails,
UC-PER-003 A3 and A4). The seeding deploy holds them, so its start does not close the bare seeds' months by force before the
story posts its history; the story closes the months before the previous one by a person (ADR-0023 amendment 2, point 5, and
amendment 3).

## Use it

- The web: `terraform output public_url`. Sign in as the demo users of `docs/demo/manual-demo.md`.
- Mailpit (invitations, password links), through SSM:
  `aws ssm start-session --profile bba --target <instance_id> --document-name AWS-StartPortForwardingSession --parameters 'portNumber=8025,localPortNumber=18025'`,
  then <http://localhost:18025>.
- A shell on the instance: `aws ssm start-session --profile bba --target <instance_id>`; the API's log is `journalctl -u bba-api`.

## Start over / tear down

- Reload the story from scratch: recreate the database (`terraform apply -replace=aws_db_instance.main`, then
  then `deploy.sh --seed`, `demo-data.py` and a plain `deploy.sh`; the bootstrap and the seeds run again on the empty database).
- Everything: `terraform destroy -var account_id=...` (the buckets are emptied by Terraform).

## What this deliberately is not

The production topology is in `docs/architecture/arquitectura-tecnica.md` (CloudFront, ALB, Multi-AZ, SES, real FEL). This is not
that. It has no TLS, no Redis (no code uses it), no high availability and no real email or tax certification.
