package khora.examples.load;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import khora.cli.Cli;
import khora.event.Query;
import khora.graph.Graph;

/** The ontology files of the load test: the upper sample, Nutrition and the four load domains. */
public final class Domains {

    /** The ontology files in load order, relative to the repo root. */
    public static final List<String> FILES = List.of(
            "examples/upper.json",
            "examples/nutrition/ontology.json",
            "examples/load/fitness.json",
            "examples/load/sleep.json",
            "examples/load/workshop.json",
            "examples/load/mountains.json");

    private Domains() {}

    /**
     * Asserts every file of {@link #FILES}, resolved from {@code repoRoot}, into the log through the CLI.
     *
     * @throws IllegalStateException with the CLI's error text when one file is refused
     */
    public static void load(Path repoRoot, Path log, Clock clock) {
        Map<String, String> env = Map.of("KHORA_LOG", log.toString(), "KHORA_ACTOR", "Ic");
        for (String file : FILES) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ByteArrayOutputStream err = new ByteArrayOutputStream();
            int code = new Cli(env, clock, new PrintStream(out, true, StandardCharsets.UTF_8),
                    new PrintStream(err, true, StandardCharsets.UTF_8))
                    .run("assert", "--file", repoRoot.resolve(file).toString());
            if (code != 0) {
                throw new IllegalStateException(file + ": exit " + code + ": " + err.toString(StandardCharsets.UTF_8));
            }
        }
    }

    /**
     * The class labelled {@code label} that is {@code member_of} the scope.
     *
     * @throws IllegalStateException when the scope has no such class
     */
    public static String classIn(Graph g, String label, String scopeId) {
        String classClass = g.classNamed("Class").orElseThrow();
        return g.query(new Query.ByType(classClass, Optional.of(scopeId), Optional.empty(), Optional.empty(),
                        Optional.empty()))
                .things().stream()
                .map(t -> t.id())
                .filter(id -> g.labelOf(id).filter(label::equals).isPresent())
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("no class " + label + " in scope " + scopeId));
    }
}
