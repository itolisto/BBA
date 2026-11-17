// Every module except `kernel`: Spring Boot BOM, web, JPA, validation, security.
plugins {
    kotlin("jvm")
    kotlin("plugin.spring")
    kotlin("plugin.jpa")
    id("io.spring.dependency-management")
}

val libs = the<VersionCatalogsExtension>().named("libs")

dependencyManagement {
    imports {
        mavenBom("org.springframework.boot:spring-boot-dependencies:${libs.findVersion("springBoot").get().requiredVersion}")
    }
}

// Kotlin classes are final and Hibernate cannot proxy a final class, so without this every LAZY association
// loads with its owner.
allOpen {
    annotation("jakarta.persistence.Entity")
    annotation("jakarta.persistence.MappedSuperclass")
    annotation("jakarta.persistence.Embeddable")
}

dependencies {
    "implementation"("org.springframework.boot:spring-boot-starter-web")
    "implementation"("org.springframework.boot:spring-boot-starter-data-jpa")
    "implementation"("org.springframework.boot:spring-boot-starter-validation")
    "implementation"("org.springframework.boot:spring-boot-starter-security")

    "implementation"("org.jetbrains.kotlin:kotlin-reflect")
    "implementation"("tools.jackson.module:jackson-module-kotlin")

    // Controllers of every module carry the OpenAPI annotations (tag = module prefix; API_CONVENTIONS.md, section 13).
    "implementation"(libs.findLibrary("springdoc-webmvc-api").get())
    // springdoc still inspects classes with Jackson 2. Its Kotlin module is what tells it that a non-null
    // Kotlin property is required, so the generated web client gets exact types. The application itself
    // serialises with Jackson 3 (above).
    "runtimeOnly"("com.fasterxml.jackson.module:jackson-module-kotlin")

    "runtimeOnly"("org.postgresql:postgresql")
}
