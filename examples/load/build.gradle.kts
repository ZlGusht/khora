plugins {
    `java-library`
}

dependencies {
    api(project(":sdk"))
    api(project(":graph"))
    api(project(":log-file"))
    api(project(":ontology"))
    api(project(":cli"))

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}
