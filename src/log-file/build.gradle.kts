plugins {
    `java-library`
}

dependencies {
    implementation(project(":engine"))
    implementation(libs.jackson.databind)

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}
