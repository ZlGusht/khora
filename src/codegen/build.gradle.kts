plugins {
    application
}

dependencies {
    // Core words only: the generator reads the core list from khora.ontology.Core.
    implementation(project(":ontology"))
    implementation(libs.jackson.databind)

    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

application {
    mainClass.set("khora.codegen.Main")
}
