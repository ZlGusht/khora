plugins {
    `java-library`
}

dependencies {
    implementation(project(":engine"))

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}
