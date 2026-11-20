plugins {
    id("kotlin-conventions")
    id("spring-conventions")
    id("test-conventions")
}

dependencies {
    implementation(project(":modules:kernel"))

    // Outgoing email over SMTP (ADR-0014): SES in production, the local catcher in development.
    implementation("org.springframework.boot:spring-boot-starter-mail")

    // The driver's error type, to read the name of the constraint that refused a write (api.persistence.Constraints); the driver
    // itself is on the runtime classpath of every module (spring-conventions).
    compileOnly("org.postgresql:postgresql")

    testImplementation(project(":modules:test-support"))
}
