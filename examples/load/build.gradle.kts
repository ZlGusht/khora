plugins {
    `java-library`
    application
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

application {
    mainClass.set("khora.examples.load.Bench")
    applicationName = "load-bench"
}
