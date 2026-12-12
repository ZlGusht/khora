# khora code

There are no modules yet. The earlier code is kept at the git tag `pre-cleanup`.

Java 25 everywhere: the code is compiled and tested with Java 25, and the Gradle daemon runs on Java 25. Gradle downloads JDK 25 by itself when the machine has none.

## Build files

The build files are Gradle scripts in the Kotlin DSL (`.kts`); the code is Java.

| File | Says |
| --- | --- |
| `settings.gradle.kts` | which modules exist, and the folder of each |
| `build.gradle.kts` (root) | what every module shares: the Java 25 toolchain, JUnit, Maven Central |
| `src/<module>/build.gradle.kts` | the module's own plugins and dependencies |
| `gradle/libs.versions.toml` | the versions of outside libraries, named as `libs.<name>` |

Java 25 is fixed in two places; change both together:

| File | Sets |
| --- | --- |
| `build.gradle.kts` | the toolchain: the Java the code is compiled and tested with |
| `gradle/gradle-daemon-jvm.properties` | the Java the Gradle daemon runs on (regenerate with `./gradlew updateDaemonJvm --jvm-version=25`) |

## Adding a module

1. Create `src/<module>/build.gradle.kts`, for example:

   ```kotlin
   plugins {
       `java-library`
   }

   dependencies {
       testImplementation(libs.junit.jupiter)
       testRuntimeOnly(libs.junit.platform.launcher)
   }
   ```

2. Add it to `settings.gradle.kts`:

   ```kotlin
   include(":<module>")
   project(":<module>").projectDir = file("src/<module>")
   ```

3. Put code in `src/<module>/src/main/java/`, tests in `src/<module>/src/test/java/`.

## Prerequisites

- **Any Java 17 or later** to start Gradle's wrapper. Gradle then switches to Java 25 for its daemon and the build, and downloads JDK 25 into `~/.gradle/jdks` if it is missing.
- Gradle comes with the wrapper.

## First run

```sh
./gradlew build
```
