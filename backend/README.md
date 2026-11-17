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
| `bba.http.trusted-proxies` | `BBA_TRUSTED_PROXIES` | Addresses or CIDR blocks of the load balancer. Without it every request seems to come from the load balancer, and the sign-in lock is shared by everyone (BR-AUTH-003) |
| `bba.auth.jwt.private-key` | `BBA_AUTH_JWT_PRIVATE_KEY` | RSA private key, PKCS#8 PEM, that signs the session tokens. The application does not start without it |
| `bba.http.secure-cookies` | | `true` except on plain-HTTP localhost |
