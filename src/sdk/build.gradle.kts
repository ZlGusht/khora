plugins {
    `java-library`
}

dependencies {
    api(project(":engine"))

    testImplementation(project(":graph"))
    testImplementation(project(":log-file"))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}
