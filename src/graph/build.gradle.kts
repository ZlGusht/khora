plugins {
    `java-library`
}

dependencies {
    implementation(project(":engine"))
    api(project(":ontology"))

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}
