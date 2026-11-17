plugins {
    id("kotlin-conventions")
    id("spring-conventions")
}

// Tests of every module run on this classpath, so one extra project dependency here makes a change in that
// module rerun every other module's tests. Only the modules of its row in backend/CLAUDE.md, "Modules": never a
// feature module.
dependencies {
    implementation(project(":modules:kernel"))
    implementation(project(":modules:platform"))
    // Puts sign-in on the test classpath of every module, so an `api` test goes through the real session.
    implementation(project(":modules:auth"))

    // Test libraries are regular dependencies of this module; a module's tests get them through
    // testImplementation(project(":modules:test-support")).
    implementation("org.springframework.boot:spring-boot-starter-test")
    implementation("org.springframework.boot:spring-boot-webmvc-test")
    implementation("org.springframework.boot:spring-boot-testcontainers")
    implementation("org.testcontainers:testcontainers-junit-jupiter")
    implementation("org.testcontainers:testcontainers-postgresql")

    // Flyway runs the migrations of ../db/migrations against the test container as the owner role.
    // Only tests do this: the application never runs migrations (ADR-0007).
    implementation("org.flywaydb:flyway-core")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("org.postgresql:postgresql")
}
