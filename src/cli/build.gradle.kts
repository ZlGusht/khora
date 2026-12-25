plugins {
    application
}

dependencies {
    implementation(project(":sdk"))
    implementation(project(":graph"))
    implementation(project(":ontology"))
    implementation(project(":log-file"))

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

application {
    mainClass.set("khora.cli.Main")
    applicationName = "khora"
}
