// Every module with tests: JUnit 5, Spring test support and Testcontainers at the versions of the Spring Boot BOM.
plugins {
    kotlin("jvm")
    id("io.spring.dependency-management")
}

val libs = the<VersionCatalogsExtension>().named("libs")

val oneDatabaseAtATime =
    gradle.sharedServices.registerIfAbsent("oneDatabaseAtATime", OneDatabaseAtATime::class) {
        maxParallelUsages.set(1)
    }

dependencyManagement {
    imports {
        mavenBom("org.springframework.boot:spring-boot-dependencies:${libs.findVersion("springBoot").get().requiredVersion}")
    }
}

dependencies {
    "testImplementation"("org.springframework.boot:spring-boot-starter-test")
    "testImplementation"("org.springframework.boot:spring-boot-webmvc-test")
    "testRuntimeOnly"("org.junit.platform:junit-platform-launcher")
}

tasks.withType<Test> {
    // Volume tests (@Tag("volume"): query plans at years of data) load a million rows; they run only with -PvolumeTests,
    // which `scripts/verify.sh --full` passes (user decision 2026-11-18). The project property is an input, so a run with
    // and one without do not share cached results.
    val volume = project.hasProperty("volumeTests")
    inputs.property("volumeTests", volume)
    useJUnitPlatform {
        if (!volume) excludeTags("volume")
    }
    // With volume tests, the modules' test tasks take turns on the shared database (OneDatabaseAtATime).
    if (volume) usesService(oneDatabaseAtATime)

    // Tests read files by paths relative to backend/ (CLAUDE.md, ERROR_CODES.md, ../db), whatever module they are in.
    workingDir = rootProject.projectDir

    // Business dates are Guatemalan (db/CLAUDE.md). Pinning the JVM zone keeps `LocalDate.now()` in fixtures on the
    // same day as the database on any host.
    systemProperty("user.timezone", "America/Guatemala")

    // The database tests build their container from ../db (ADR-0013, "Cross-directory references"). Declared as
    // inputs for every module, so editing a migration reruns the tests instead of restoring old results from the
    // build cache.
    inputs.dir(rootProject.layout.projectDirectory.dir("../db/migrations"))
        .withPropertyName("dbMigrations")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.dir(rootProject.layout.projectDirectory.dir("../db/bootstrap"))
        .withPropertyName("dbBootstrap")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    // The chart of accounts the `ledger` tests load (TC-COA-*: "Seeded V41 chart").
    inputs.dir(rootProject.layout.projectDirectory.dir("../db/seeds/data"))
        .withPropertyName("dbSeedData")
        .withPathSensitivity(PathSensitivity.RELATIVE)
}
