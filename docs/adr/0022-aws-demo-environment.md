# ADR-0022: A demo environment on AWS: one instance, one RDS, plain HTTP

- **Status:** Proposed. The user decided on 2026-12-07 and 2026-12-08, while building it: a dedicated AWS account reached by the CLI profile `bba`; RDS for the database; the API and the web on one EC2 instance, the cheapest that holds both; plain HTTP on the instance's address; a seed guard of the demo's own in the deploy bundle (not a change to the repository's guard); and one guarded change to `db/bootstrap/010-roles.sh`. The text below is Claude's, to be accepted on review.
- **Date:** 2026-12-08
- **Deciders:** Mauricio Flores

## Context
The client's demo has run only on a developer's machine. The user wants it on AWS, cheaply, with the demo story loaded (`scripts/demo-data.py`). No ADR covers hosting: ADR-0002 and `docs/architecture/arquitectura-tecnica.md` describe the production design (CloudFront and WAF, an ALB, an Auto Scaling group, Multi-AZ RDS, ElastiCache, SES, real FEL), none of which a demo needs.

Facts of the code that shape it:

- The sale invoices need a FEL certifier, and the only one there is is the simulated one, which runs only under the `dev` or `test` profile and never `prod` (BR-INT-006, ADR-0018). The demo story records sales.
- The seeds (`db/seeds/`) refuse to run unless the database stores `bba.allow_seeds = on`, which the bootstrap sets only for local databases (ADR-0011, `db/CLAUDE.md`). A managed PostgreSQL gives no one the right to store that setting: on RDS even `rds_superuser` is refused (found 2026-12-08).
- The same bootstrap (`db/bootstrap/010-roles.sh`) assumes a superuser. On RDS the master user is not one, and RDS does not make it a member of the roles it creates.
- The session cookies are `Secure` and `SameSite=Lax` and the API shares one origin with the web (ADR-0006). The API reads S3 with presigned links through the default credentials chain (ADR-0019). No code uses Redis.

## Options considered
1. **The production design, smaller.** CloudFront, ALB, an Auto Scaling group of one, RDS. Right shape, about three times the cost, and the TLS and domain work the demo does not need.
2. **One EC2 instance (nginx, the API, Mailpit) and one RDS, plain HTTP on an Elastic IP.** About US$30 a month, and `terraform destroy` stops it. Passwords cross the network in clear; the demo password is in the repository.
3. **PostgreSQL in Docker on the same instance.** Cheaper, and the bootstrap and the seed guard work unchanged. The user asked for RDS.

For the seed mark on RDS: (a) change `db/seeds/000_guard.sql` to accept a second mark, permanently in every environment; (b) the deploy bundle replaces the guard for this one database; (c) load the seeds on a local database and copy the data (forced row-level security makes a restore fail and the story's simulated certifier keeps state of its own).

## Decision
Option 2, with RDS, in a dedicated AWS account (`infra/aws-demo/`, Terraform, the profile `bba`, the provider refuses any other account id). The API runs under the profiles `dev,awsdemo`: `dev` keeps the simulated certifier legal and `awsdemo` (`/etc/bba/application-awsdemo.yml`, written at deploy time) overrides every local-only value of `application-dev.yml` (the MinIO stand-in, the open OpenAPI path, the ephemeral signing key, plain-HTTP cookies, Mailpit's port). Real FEL and the `prod` profile are untouched.

The seed mark: option (b). The deploy bundle ships `infra/aws-demo/seeds/000_guard.sql` in place of `db/seeds/000_guard.sql`. It accepts a comment on the database, `bba-demo: seeds allowed`, which the deploy script sets as the last step of the bootstrap, only after the repository's script exited 0. The repository's guard, the compose stack and the tests are unchanged. The demo's mark is weaker than the repository's: the owner role that runs the seeds could set it itself. That is accepted for this one database, which never holds real data.

The bootstrap script gets two guards keyed on the connecting user not being a superuser: it grants `bba_owner` to that user (so the user can hand the database over and change default privileges), and it does not try to store `bba.allow_seeds` (which could not be stored, whatever its value; without the mark the repository's guard refuses seeds, the safe side). A superuser (the local stack, the tests) takes neither branch.

## Consequences
- Qualified for this one database, by this ADR: `db/CLAUDE.md` ("seeds never run in production", the guard and its bootstrap mark) and the header of `db/seeds/000_guard.sql`, ADR-0011's seeds paragraph and `docker-compose.yml`'s "never set outside local development" comment, which stay true for every other database; and the `dev`-only intent of BR-INT-006 and ADR-0018, which this environment meets by running `dev` on a public address with its local-only values overridden.
- `db/bootstrap/010-roles.sh` changes (its header says so); the local stack and the tests behave as before (checked 2026-12-08, with two Testcontainers tests).
- `docs/architecture/arquitectura-tecnica.md` is not contradicted: it describes production, and this is not production. It needs no revision.
- The environment is plain HTTP, has no high availability, no real email (Mailpit keeps the messages on the box) and no real certification. It must not hold real data.
- The story script runs only July to December 2026 and once per database; reloading means recreating the database.
- Access to the box is through SSM, never SSH; the deploy is `infra/aws-demo/scripts/deploy.sh` (how to use it: `infra/aws-demo/README.md`).
