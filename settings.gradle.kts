plugins {
    // Downloads JDK 25 for the toolchain when none is installed locally.
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "khora"

// Modules live in src/<module>. Add each as:
// include(":<module>")
// project(":<module>").projectDir = file("src/<module>")

include(":event")
project(":event").projectDir = file("src/event")

include(":engine")
project(":engine").projectDir = file("src/engine")

include(":log-file")
project(":log-file").projectDir = file("src/log-file")

include(":graph")
project(":graph").projectDir = file("src/graph")

include(":sdk")
project(":sdk").projectDir = file("src/sdk")

include(":cli")
project(":cli").projectDir = file("src/cli")

include(":ontology")
project(":ontology").projectDir = file("src/ontology")
