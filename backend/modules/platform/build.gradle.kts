plugins {
    id("kotlin-conventions")
    id("spring-conventions")
    id("test-conventions")
}

dependencies {
    implementation(project(":modules:kernel"))

    // Outgoing email over SMTP (ADR-0014): SES in production, the local catcher in development.
    implementation("org.springframework.boot:spring-boot-starter-mail")

    testImplementation(project(":modules:test-support"))
}
