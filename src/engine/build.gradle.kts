plugins {
    `java-library`
}

dependencies {
    api(project(":event"))

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}
