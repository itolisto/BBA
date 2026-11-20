# backend

Kotlin / Spring Boot API for BBA CORE. Rules and the module table: `CLAUDE.md`. What the system does: `usecase/` and `rules/`.

```sh
./gradlew check                                  # formatter check, every module's tests, architecture and registry tests
./gradlew ktlintFormat                           # fix formatting
./gradlew :app:bootRun --args='--spring.profiles.active=dev'   # needs the local database (../db/README.md)
./gradlew :app:test --tests '*OpenApiSnapshotTest' -PupdateApiSnapshot   # regenerate openapi.json after changing an endpoint
```

The build needs JDK 21. Gradle downloads one when it finds none; to use a JDK that Gradle does not detect (for example Homebrew's), add `org.gradle.java.installations.paths=<path>` to `~/.gradle/gradle.properties`. The tests need Docker running (Testcontainers).

With the `dev` profile the API listens on `http://localhost:8080`, serves its OpenAPI document at `/v3/api-docs`, accepts the origin `http://localhost:4200` (the Angular dev server), trusts `X-Forwarded-For` from loopback (so a browser test can name its own address for the sign-in lock, BR-AUTH-003) and signs session tokens with a key made at start-up, so a restart signs everyone out. The demo users are in `../db/seeds/README.md`.

## Configuration

Defaults: `modules/platform/src/main/resources/application.yml`. Outside development every one of these is required, and the defaults are the closed ones.

| Setting | Environment | What |
|---|---|---|
| `spring.datasource.url`, `.password` | `BBA_DB_URL`, `BBA_DB_PASSWORD` | The database, as the application role `bba_app`. Never the owner role |
| `bba.http.allowed-origins` | `BBA_ALLOWED_ORIGINS` | Origin of the web application. Empty refuses every non-GET (CSRF, ADR-0006) |
| `bba.http.trusted-proxies` | `BBA_TRUSTED_PROXIES` | **Required**: the application does not start without it. Addresses or CIDR blocks of the load balancer, or `none` when clients connect directly. A wrong value matters because the sign-in lock counts failures per network address (BR-AUTH-003): behind an unlisted balancer every user has the balancer's address and five wrong passwords by anyone lock everybody for 15 minutes |
| `bba.auth.jwt.private-key` | `BBA_AUTH_JWT_PRIVATE_KEY` | RSA private key, PKCS#8 PEM, that signs the session tokens. The application does not start without it |
| `bba.http.secure-cookies` | | `true` except on plain-HTTP localhost |
| `bba.mail.from` | `BBA_MAIL_FROM` | The `From` of every email, an address of the domain verified in SES (ADR-0014). Required while the sender runs |
| `bba.mail.web-base-url` | `BBA_WEB_BASE_URL` | The web application's address, for the links in an email. Required while the sender runs |
| `bba.mail.sender.enabled` | | `true` (the default) sends the outbox every few seconds; tests turn it off |
| `spring.mail.host`, `.port`, `.username`, `.password` | `SPRING_MAIL_HOST`, `SPRING_MAIL_PORT`, `SPRING_MAIL_USERNAME`, `SPRING_MAIL_PASSWORD` | Amazon SES's SMTP endpoint of the region (port 587, STARTTLS required) and its SMTP credentials, from the secret store. Without a host the application does not start while the sender runs |
| `bba.reports.csv-max-lines` | | Lines one CSV download of a book may hold (default 50 000); over it the request answers `FIN_EXPORT_TOO_LARGE` (UC-FIN-002, UC-FIN-003) |
| `bba.reports.page-max-lines` | | Lines one page of the journal book holds before it ends early (default 5 000) |

## Before go-live

- Set `BBA_TRUSTED_PROXIES` to the load balancer's address range, never `none` when a balancer is in front. Look for the warning "X-Forwarded-For arrived from ... which is not in bba.http.trusted-proxies" in the log of the first requests: it means the range is wrong.
- Check it from two different computers: five wrong passwords from the first must lock it (`429 AUTH_ACCOUNT_LOCKED`) and leave the second able to sign in. TC-AUTH-001-30 does the same against the test setup.
- Email (ADR-0014): verify the sending domain in SES (SPF, DKIM, DMARC), ask AWS to take the account out of the SES sandbox, and decide how bounces and complaints are handled (SES notifications). Then send one invitation and one reset to a real inbox and check that the link opens the right page.
