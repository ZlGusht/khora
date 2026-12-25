plugins {
    `java-library`
}

dependencies {
    api(project(":engine"))

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}
