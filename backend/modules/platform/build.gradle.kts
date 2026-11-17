plugins {
    id("kotlin-conventions")
    id("spring-conventions")
    id("test-conventions")
}

dependencies {
    implementation(project(":modules:kernel"))

    testImplementation(project(":modules:test-support"))
}
