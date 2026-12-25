plugins {
    application
}

// The generator's classpath: codegen and what it needs at run time.
val codegen = configurations.create("codegen")

dependencies {
    codegen(project(":codegen"))

    implementation(project(":sdk"))
    implementation(project(":graph"))
    implementation(project(":log-file"))
    implementation(project(":ontology"))

    testImplementation(project(":cli"))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

val generatedDir = layout.buildDirectory.dir("generated/sources/khora")
val ontologies = listOf(rootProject.file("examples/upper.json"), file("ontology.json"))

// The core list comes from khora.ontology.Core; then the upper ontology, then Nutrition, whose classes get types.
val generateTypes = tasks.register<JavaExec>("generateTypes") {
    description = "Generates the Nutrition types from the ontology files."
    classpath = codegen
    mainClass.set("khora.codegen.Main")
    inputs.files(ontologies)
    outputs.dir(generatedDir)
    doFirst { delete(generatedDir) }
    args(listOf("--out", generatedDir.get().asFile.path, "--package", "khora.examples.nutrition.types")
            + ontologies.map { it.path })
}

sourceSets.main {
    java.srcDir(generatedDir)
}

tasks.compileJava {
    dependsOn(generateTypes)
}

application {
    mainClass.set("khora.examples.nutrition.RecordMeal")
    applicationName = "record-meal"
}
