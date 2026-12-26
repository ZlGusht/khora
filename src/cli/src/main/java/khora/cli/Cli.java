package khora.cli;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import khora.engine.Engine;
import khora.engine.LoggedEvent;
import khora.event.Actor;
import khora.event.EventId;
import khora.event.EventJson;
import khora.event.Identity.Id;
import khora.event.Query;
import khora.event.Result;
import khora.event.Tuple;
import khora.event.Value.Ref;
import khora.graph.Graph;
import khora.graph.GraphSurface;
import khora.log.file.FileEventLog;
import khora.log.file.LogFormatException;
import khora.log.file.LogVersionException;
import khora.ontology.CoreOntologySurface;
import khora.ontology.Refusal;
import khora.sdk.Khora;
import khora.sdk.Receipt;
import khora.sdk.RefusedException;
import khora.sdk.Tuples;

/**
 * The command line: {@code assert}, {@code query}, {@code log} and {@code help}. {@code assert} and {@code query}
 * open the file log, seed the core ontology into an empty log (a log that does not start with the
 * seed is refused: Disposable log), catch a fresh graph up from position 1, register the checked SDK
 * after it, and act; {@code log} only reads the file.
 *
 * <p>Exit codes: 0 success; 2 a user error (missing environment, bad input, refused tuples, unknown
 * stored ids, an unknown or ambiguous label, a log path that cannot be opened, a Disposable log, the graph behind
 * {@code --at-least}); 1 a broken log (a malformed line, or the log file failing to read or write).
 * An assert the graph skips anyway is not an error: {@code assert} warns about it on stderr.
 */
public final class Cli {

    static final String USAGE = """
            usage:
              khora assert '<json>' | khora assert --file PATH
                  tuples: [[identity], [identity, attribute, value], ...]; prints <event id> <position>
                  a value {"class": "LABEL"} is a ref to the stored class with that label
              khora query --type CLASS [--scope SCOPE] [--time-attr A --from YYYY-MM-DD --to YYYY-MM-DD]
                          [--at-least N] [--json]
                  CLASS and SCOPE are labels; instances of subclasses of CLASS are found too
              khora query --related-to ID --via ATTRIBUTE [--at-least N] [--json]
                  prints the things found as text; --json prints the result as one JSON line
              khora log [--from N]
                  prints the events from position N (default 1), one per line: <position> <event JSON>
              khora help | khora --help
                  prints this

            environment:
              KHORA_ACTOR          who emits the event; required for assert and query
              KHORA_ON_BEHALF_OF   optional: whom the actor acts for
              KHORA_LOG            the log file; default ~/.khora/events.jsonl

            exit codes:
              0  success
              2  a user error: bad input, refused tuples, missing KHORA_ACTOR, an unusable KHORA_LOG,
                 a log in another format or not started by the core seed (Disposable log: delete it),
                 an unknown stored id,
                 an unknown or ambiguous label, the graph behind --at-least
              1  a broken log: a malformed line, or the file failing to read or write""";

    static final String HELP_HINT = "run \"khora help\" for usage";

    private static final Actor GRAPH = new Actor("khora:graph", Optional.empty());
    private static final Actor ONTOLOGY = new Actor("khora:ontology", Optional.empty());

    /** A mistake in what the user gave; exit code 2. */
    private static final class UserError extends RuntimeException {
        UserError(String message) {
            super(message);
        }
    }

    private final Map<String, String> env;
    private final Clock clock;
    private final PrintStream out;
    private final PrintStream err;

    public Cli(Map<String, String> env, Clock clock, PrintStream out, PrintStream err) {
        this.env = env;
        this.clock = clock;
        this.out = out;
        this.err = err;
    }

    /** Runs one command and returns the exit code. */
    public int run(String... args) {
        try {
            if (args.length == 0) {
                err.println(USAGE);
                return 2;
            }
            List<String> rest = List.of(args).subList(1, args.length);
            switch (args[0]) {
                case "assert" -> assertCommand(rest);
                case "query" -> queryCommand(rest);
                case "log" -> logCommand(rest);
                case "help", "--help" -> out.println(USAGE);
                default -> {
                    err.println("khora: unknown command: " + args[0]);
                    err.println(HELP_HINT);
                    return 2;
                }
            }
            return 0;
        } catch (RefusedException e) {
            for (Refusal r : e.refusals()) {
                err.println("assert refused: tuple " + r.tupleIndex() + ": " + r.reason());
            }
            return 2;
        } catch (UserError e) {
            err.println("khora: " + e.getMessage());
            err.println(HELP_HINT);
            return 2;
        } catch (LogVersionException e) {
            err.println("khora: " + logPath() + ": " + e.getMessage());
            err.println(HELP_HINT);
            return 2;
        } catch (LogFormatException | UncheckedIOException e) {
            err.println("khora: broken log " + logPath() + ": " + e.getMessage());
            return 1;
        }
    }

    // ---- commands ----

    private void assertCommand(List<String> args) {
        boolean file = args.size() == 2 && args.getFirst().equals("--file");
        if (!file && (args.size() != 1 || args.getFirst().equals("--file"))) {
            throw new UserError("assert takes one JSON argument, or --file PATH");
        }
        Actor actor = actor();
        JsonNode root = parse(file ? readFile(args.get(1)) : args.getFirst());
        Run run = open(actor);
        List<Tuple> tuples;
        try {
            tuples = TupleJson.read(root, run.graph()::classNamed);
        } catch (IllegalArgumentException e) {
            throw new UserError("assert refused: " + e.getMessage());
        }
        requireStored(tuples, run.graph());
        Receipt r = run.khora().assertTuples(tuples, Optional.of(clock.instant()));
        out.println(r.id() + " " + r.position());
        warnIfSkipped(run.surface(), r.id(), err);
    }

    private void queryCommand(List<String> args) {
        boolean json = args.contains("--json");
        if (json) {
            args = new ArrayList<>(args);
            args.remove("--json");
        }
        Map<String, String> flags = flags(args,
                Set.of("--type", "--scope", "--time-attr", "--from", "--to", "--related-to", "--via", "--at-least"));
        long atLeast = flags.containsKey("--at-least") ? number("--at-least", flags.get("--at-least")) : 0;
        Query query = query(flags);
        Actor actor = actor();
        Run run = open(actor);
        // Khora checks this too, but labels must resolve against a graph that has reached --at-least.
        long applied = run.surface().appliedPosition();
        if (applied < atLeast) {
            throw new UserError("the log is applied up to position " + applied + ", query needs at least " + atLeast);
        }
        Result result;
        try {
            result = run.khora().query(resolve(query, run.graph()), atLeast);
        } catch (IllegalStateException e) {
            throw new UserError(e.getMessage());
        }
        if (json) {
            out.println(EventJson.write(result));
        } else {
            ResultText.lines(result, clock.getZone()).forEach(out::println);
        }
    }

    private void logCommand(List<String> args) {
        Map<String, String> flags = flags(args, Set.of("--from"));
        long from = flags.containsKey("--from") ? number("--from", flags.get("--from")) : 1;
        if (from < 1) {
            throw new UserError("--from must be 1 or more");
        }
        // The file only: no graph, no engine; log works on a log whose asserts the graph would skip.
        for (LoggedEvent e : openLog().readFrom(from)) {
            out.println(e.position() + " " + EventJson.write(e.event()));
        }
    }

    // ---- the run's surfaces ----

    /** One run's surfaces: the SDK, the graph it caught up, and the graph's surface on the bus. */
    private record Run(Khora khora, Graph graph, GraphSurface surface) {}

    private Run open(Actor actor) {
        FileEventLog log = openLog();
        Engine engine = new Engine(log, clock);
        CoreOntologySurface core = new CoreOntologySurface(engine, ONTOLOGY);
        engine.register(core, engine.lastPosition() + 1);
        try {
            core.ensureSeeded(log);
        } catch (IllegalStateException e) {
            throw new UserError("KHORA_LOG " + logPath() + ": " + e.getMessage());
        }
        Graph graph = new Graph();
        GraphSurface surface = new GraphSurface(graph, engine, GRAPH);
        engine.register(surface, 1);
        Khora khora = new Khora(engine, actor, clock, graph, surface::appliedPosition, graph, Optional.empty());
        engine.register(khora, engine.lastPosition() + 1);
        return new Run(khora, graph, surface);
    }

    /**
     * Refuses tuples naming a stored id the caught-up graph does not have: a {@code retracted}
     * identity must be a stored statement, any other identity or ref target a stored thing. The
     * ontology check does not look at {@code retracted} tuples, nor at ref targets of a property
     * with no range; so an assert the graph would skip is not logged.
     *
     * @throws RefusedException naming the first such tuple
     */
    private static void requireStored(List<Tuple> tuples, Graph graph) {
        for (int n = 0; n < tuples.size(); n++) {
            Tuple t = tuples.get(n);
            if (t.identity() instanceof Id(String id)) {
                boolean retract = t.attribute().orElse("").equals(Tuples.RETRACTED);
                if (retract ? !graph.hasStatement(id) : !graph.hasThing(id)) {
                    throw refused(n, "no stored " + (retract ? "statement " : "thing ") + id);
                }
            }
            if (t.value().orElse(null) instanceof Ref(Id(String target)) && !graph.hasThing(target)) {
                throw refused(n, "no stored thing " + target);
            }
        }
    }

    private static RefusedException refused(int tuple, String reason) {
        return new RefusedException(List.of(new Refusal(tuple, reason)));
    }

    /** The file log at {@code KHORA_LOG}; a path that is not usable as a log file is a user error. */
    private FileEventLog openLog() {
        Path path;
        try {
            path = logPath();
        } catch (InvalidPathException e) {
            throw new UserError("KHORA_LOG is not a usable path: " + e.getMessage());
        }
        try {
            return new FileEventLog(path);
        } catch (UncheckedIOException e) {
            throw new UserError("KHORA_LOG " + path + " cannot be opened as a log file: " + e.getCause().getMessage());
        }
    }

    /**
     * Warns on {@code err} when {@code surface} skipped the event {@code id}: it is logged, but the
     * graph will not apply it. Not an error; the exit code stays 0.
     */
    static void warnIfSkipped(GraphSurface surface, EventId id, PrintStream err) {
        String reason = surface.refused().get(id);
        if (reason != null) {
            err.println("warning: the graph skipped this event: " + reason);
        }
    }

    // ---- input ----

    private static JsonNode parse(String json) {
        try {
            return TupleJson.parse(json);
        } catch (IllegalArgumentException e) {
            throw new UserError("assert refused: " + e.getMessage());
        }
    }

    private static String readFile(String name) {
        try {
            return Files.readString(Path.of(name));
        } catch (IOException | InvalidPathException e) {
            throw new UserError("cannot read --file " + name + ": " + e.getMessage());
        }
    }

    // ---- environment ----

    private Actor actor() {
        String id = env.get("KHORA_ACTOR");
        if (id == null || id.isBlank()) {
            throw new UserError("KHORA_ACTOR is not set; it names who emits the event");
        }
        return new Actor(id, Optional.ofNullable(env.get("KHORA_ON_BEHALF_OF")).filter(s -> !s.isBlank()));
    }

    private Path logPath() {
        String path = env.get("KHORA_LOG");
        if (path == null || path.isBlank()) {
            return Path.of(System.getProperty("user.home"), ".khora", "events.jsonl");
        }
        return Path.of(path);
    }

    // ---- arguments ----

    private static Map<String, String> flags(List<String> args, Set<String> known) {
        Map<String, String> flags = new HashMap<>();
        for (int i = 0; i < args.size(); i += 2) {
            String flag = args.get(i);
            if (!known.contains(flag)) {
                throw new UserError("unknown flag: " + flag);
            }
            if (i + 1 >= args.size()) {
                throw new UserError(flag + " needs a value");
            }
            if (flags.put(flag, args.get(i + 1)) != null) {
                throw new UserError(flag + " given twice");
            }
        }
        return flags;
    }

    private Query query(Map<String, String> flags) {
        boolean byType = flags.containsKey("--type");
        boolean related = flags.containsKey("--related-to") || flags.containsKey("--via");
        if (byType == related) {
            throw new UserError("query needs either --type or --related-to with --via");
        }
        if (related) {
            if (!flags.containsKey("--related-to") || !flags.containsKey("--via")) {
                throw new UserError("--related-to and --via go together");
            }
            for (String f : List.of("--scope", "--time-attr", "--from", "--to")) {
                if (flags.containsKey(f)) {
                    throw new UserError(f + " applies to --type only");
                }
            }
            return new Query.RelatedTo(flags.get("--related-to"), flags.get("--via"));
        }
        Optional<String> timeAttribute = Optional.ofNullable(flags.get("--time-attr"));
        Optional<Instant> from = Optional.ofNullable(flags.get("--from")).map(d -> startOfDay("--from", d));
        Optional<Instant> to = Optional.ofNullable(flags.get("--to")).map(d -> startOfDay("--to", d));
        if ((from.isPresent() || to.isPresent()) && timeAttribute.isEmpty()) {
            throw new UserError("--from and --to need --time-attr");
        }
        // The class and scope labels stand in the id slots until resolve swaps in the stored ids.
        return new Query.ByType(flags.get("--type"), Optional.ofNullable(flags.get("--scope")), timeAttribute, from, to);
    }

    /**
     * The query with its class and scope labels resolved to the stored ids. A label nothing has is a
     * user error, and so is an ambiguous label, naming every id that has it.
     */
    private static Query resolve(Query query, Graph graph) {
        if (!(query instanceof Query.ByType b)) {
            return query;
        }
        try {
            String classId = graph.classNamed(b.classId())
                    .orElseThrow(() -> new UserError("no class has the label " + b.classId()));
            Optional<String> scopeId = b.scopeId().map(s -> graph.scopeNamed(s)
                    .orElseThrow(() -> new UserError("no scope has the label " + s)));
            return new Query.ByType(classId, scopeId, b.timeAttribute(), b.from(), b.to());
        } catch (IllegalArgumentException e) {
            throw new UserError(e.getMessage());
        }
    }

    /** The start of the day {@code date} in the clock's zone. */
    private Instant startOfDay(String flag, String date) {
        try {
            return LocalDate.parse(date).atStartOfDay(clock.getZone()).toInstant();
        } catch (DateTimeParseException e) {
            throw new UserError(flag + " must be a date YYYY-MM-DD: " + date);
        }
    }

    private static long number(String flag, String text) {
        try {
            return Long.parseLong(text);
        } catch (NumberFormatException e) {
            throw new UserError(flag + " must be a whole number: " + text);
        }
    }
}
