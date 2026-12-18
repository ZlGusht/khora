# khora code

## Modules

| Module | Holds |
| --- | --- |
| `event` | the event model (events, actors, tuples, values, queries, results) and its JSON form, `EventJson` |
| `engine` | the event bus: logs every emitted event first, then delivers it to the registered surfaces |
| `log-file` | the event log kept in one file, one JSON line per event |
| `graph` | the in-memory graph: applies asserts and answers reads on the bus |
| `sdk` | what callers use: `Tuples` to build an assert, `Khora` to assert and query as one actor |
| `cli` | the `khora` command line: `assert`, `query`, `log` |

The earlier code is kept at the git tag `pre-cleanup`.

## Running the CLI

```sh
./gradlew :cli:installDist
export KHORA_ACTOR=Ic
src/cli/build/install/khora/bin/khora assert '[["_:n"], ["_:n", "kind", {"text": "Note"}]]'
src/cli/build/install/khora/bin/khora query --kind Note
src/cli/build/install/khora/bin/khora log --from 1
```

Commands:

- `assert '<json>'`: an array of `[identity]` (creates a new thing) or `[identity, attribute, value]`. An identity or ref target is a new thing named `_:…`, created in the same assert, or a stored thing's id `<event id>/<n>`; a create always names a new thing. A value is `{"text": …}`, `{"number": …}`, `{"instant": "ISO-8601"}` or `{"ref": "_:x" | "<id>"}`. `["<statement id>", "retracted", {"text": "true"}]` retracts a stored statement; a value is replaced by retracting the old statement and asserting a new one. Stored ids are checked against the log first: an unknown one is refused (exit 2) and nothing is logged. Prints `<event id> <position>`; the thing or statement made by the tuple at 0-based index n gets the id `<event id>/<n>`.
- `query --kind K [--time-attr A --from YYYY-MM-DD --to YYYY-MM-DD] [--at-least N]`: dates are days in the local time zone, `--to` exclusive. `--at-least N` refuses the query (exit 2) unless the graph has applied the log up to position N. Prints the result as JSON.
- `query --related-to <id> --via <attribute> [--at-least N]`
- `log [--from N]`: prints the events from position N (default 1), one line each: `<position> <event JSON>`. It reads the file only, not the graph.

Environment:

| Variable | Means |
| --- | --- |
| `KHORA_ACTOR` | who emits the event; required for `assert` and `query` |
| `KHORA_ON_BEHALF_OF` | optional: whom the actor acts for |
| `KHORA_LOG` | the log file; default `~/.khora/events.jsonl` |

Exit codes: 0 success, 2 a user error (missing `KHORA_ACTOR`, bad input, refused tuples, a `KHORA_LOG` that cannot be opened, an unknown stored id, the graph behind `--at-least`), 1 a broken log (a malformed line, or the file failing to read or write).

An assert the graph cannot apply (for example a `retracted` naming no stored statement) stays in the log, but the graph skips it whole, every time it reads the log; it does not break later commands.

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
