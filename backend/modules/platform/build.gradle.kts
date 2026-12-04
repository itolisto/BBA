plugins {
    id("kotlin-conventions")
    id("spring-conventions")
    id("test-conventions")
}

val libs = the<VersionCatalogsExtension>().named("libs")

dependencies {
    implementation(project(":modules:kernel"))

    // Outgoing email over SMTP (ADR-0014): SES in production, the local catcher in development.
    implementation("org.springframework.boot:spring-boot-starter-mail")

    // The file store (ADR-0019): S3 and its presigner, over the JDK's URL connection (no Netty, no Apache client).
    implementation(platform(libs.findLibrary("aws-sdk-bom").get()))
    implementation("software.amazon.awssdk:s3")
    implementation("software.amazon.awssdk:url-connection-client")

    // The driver's error type, to read the name of the constraint that refused a write (api.persistence.Constraints); the driver
    // itself is on the runtime classpath of every module (spring-conventions).
    compileOnly("org.postgresql:postgresql")

    testImplementation(project(":modules:test-support"))
}
