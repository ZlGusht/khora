plugins {
    `java-library`
}

dependencies {
    api(project(":engine"))
    api(project(":ontology"))

    testImplementation(project(":graph"))
    testImplementation(project(":log-file"))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}
