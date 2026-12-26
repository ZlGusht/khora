package khora.examples.load;

import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.io.RandomAccessFile;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import khora.engine.Engine;
import khora.event.Actor;
import khora.event.EventJson;
import khora.event.Query;
import khora.event.Result;
import khora.graph.Graph;
import khora.graph.GraphSurface;
import khora.log.file.FileEventLog;
import khora.ontology.CoreOntologySurface;
import khora.sdk.Khora;

/**
 * The load bench: per size, writes records into a fresh log with {@link Generator}, then measures the
 * log, a replay of it into a fresh graph, thirteen queries and the heap, and writes a Markdown table.
 * Each size leaves {@code <work>/<size>/written.jsonl}, a copy of the log taken right after the write and before
 * any query, so {@code run.sh} can time the CLI on the log as written, and {@code label.txt} with the size label.
 */
public final class Bench {

    private static final Instant DAY_START = Instant.parse("2026-01-01T00:00:00Z");
    private static final int RUNS = 5;
    private static final int DEFAULT_BATCH = 1000;
    private static final int DEFAULT_SINGLE_SIZE = 10_000;

    private Bench() {}

    /** What one size measured; {@code failure} is empty when the size finished. */
    private record Sized(int size, Optional<String> failure, int written, boolean stoppedAtLimit, Duration writeTook,
            long bytes, long events, long statements, Duration start, long heapBytes, List<QueryRow> queries,
            String sessionNote, String workoutNote, String outingNote, int batch, Optional<Single> single) {
        Sized withSingle(Single s) {
            return new Sized(size, failure, written, stoppedAtLimit, writeTook, bytes, events, statements, start,
                    heapBytes, queries, sessionNote, workoutNote, outingNote, batch, Optional.of(s));
        }
    }

    /** The same size written once more with batch 1, on its own log: how many records and how long. */
    private record Single(int written, boolean stoppedAtLimit, Duration took, Optional<String> failure) {}

    private record QueryRow(String name, long graphNanos, long medianNanos, int things, long answerBytes, long resultBytes) {}

    /**
     * Runs every size with batch 1 and writes the results to {@code results}; {@code main} defaults to batch 1000.
     *
     * @return 0, or 1 when no size finished
     */
    public static int run(List<Integer> sizes, Duration limit, Path workDir, Path results, PrintStream out) {
        // batch 1 is today's one assert per record, which the older tests of this bench rely on (after_meal needs several groups)
        return run(sizes, limit, workDir, results, out, 1, DEFAULT_SINGLE_SIZE);
    }

    /** As above with the default single size. */
    public static int run(List<Integer> sizes, Duration limit, Path workDir, Path results, PrintStream out,
            int batch) {
        return run(sizes, limit, workDir, results, out, batch, DEFAULT_SINGLE_SIZE);
    }

    /**
     * As above, writing each size in groups of {@code batch} records; the size equal to {@code singleSize} is also
     * written with batch 1 on its own log.
     */
    public static int run(List<Integer> sizes, Duration limit, Path workDir, Path results, PrintStream out,
            int batch, int singleSize) {
        return run(sizes, limit, workDir, results, out, batch, singleSize, Generator.DEFAULT_TRACK_POINTS);
    }

    /** As above with {@code trackPoints} TrackPoints in every tracked outing. */
    public static int run(List<Integer> sizes, Duration limit, Path workDir, Path results, PrintStream out,
            int batch, int singleSize, int trackPoints) {
        Path root = repoRoot();
        List<Sized> done = new ArrayList<>();
        for (int size : sizes) {
            out.println("size " + size + " ...");
            Sized s = one(root, size, limit, batch, singleSize, trackPoints,
                    workDir.resolve(Integer.toString(size)).resolve("events.jsonl"), out);
            done.add(s);
            out.println("size " + size + ": " + s.failure().orElse(s.written() + " records"));
            write(results, done, limit);
        }
        write(results, done, limit);
        out.println("results: " + results);
        return done.stream().anyMatch(s -> s.failure().isEmpty()) ? 0 : 1;
    }

    private static Sized one(Path root, int size, Duration limit, int batch, int singleSize,
            int trackPoints, Path log, PrintStream out) {
        String stage = "while writing";
        int written = -1;
        try {
            Files.createDirectories(log.getParent());
            Files.deleteIfExists(log);
            Generator.Written w = write(root, log, size, limit, batch, trackPoints);
            written = w.records();
            // the log exactly as written, before any query appends to it: run.sh times the CLI on this copy
            Files.copy(log, log.resolveSibling("written.jsonl"), StandardCopyOption.REPLACE_EXISTING);
            out.println("  written " + w.records() + " in " + w.took().toMillis() + " ms");
            stage = "while measuring";
            long bytes = Files.size(log);
            long events = lines(log);
            Sized sized = measure(size, log, w, bytes, events, batch);
            if (size == singleSize) {
                sized = sized.withSingle(single(root, size, limit, trackPoints, log, out));
            }
            Files.writeString(log.resolveSibling("label.txt"), label(sized) + "\n");
            return sized;
        } catch (OutOfMemoryError e) {
            return failed(size, "out of memory " + stage
                    + (written >= 0 ? " (" + written + " records written)" : " (records written unknown)"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The batch-1 write of the same size on its own log; a failure is reported, not thrown. */
    private static Single single(Path root, int size, Duration limit, int trackPoints, Path log, PrintStream out) {
        try {
            Path singleLog = log.getParent().resolveSibling(size + "-single").resolve("events.jsonl");
            Files.createDirectories(singleLog.getParent());
            Files.deleteIfExists(singleLog);
            Generator.Written s1 = write(root, singleLog, size, limit, 1, trackPoints);
            out.println("  batch 1: written " + s1.records() + " in " + s1.took().toMillis() + " ms");
            return new Single(s1.records(), s1.stoppedAtLimit(), s1.took(), Optional.empty());
        } catch (OutOfMemoryError | IOException | RuntimeException e) {
            out.println("  batch 1: failed (" + e + ")");
            return new Single(0, false, Duration.ZERO, Optional.of(e instanceof OutOfMemoryError ? "out of memory" : e.toString()));
        }
    }

    /** The size as requested, and when the write limit stopped it, how many records were really written. */
    private static String label(Sized s) {
        return s.stoppedAtLimit() ? s.size() + " (stopped: " + s.written() + " written)" : Integer.toString(s.size());
    }

    private static Sized failed(int size, String why) {
        return new Sized(size, Optional.of(why), 0, false, Duration.ZERO, 0, 0, 0, Duration.ZERO, 0, List.of(), "",
                "", "", 0, Optional.empty());
    }

    /** Written in its own frame so the generator and its graph are unreachable afterwards. */
    private static Generator.Written write(Path root, Path log, int size, Duration limit, int batch,
            int trackPoints) {
        Generator gen = Generator.open(root, log, Clock.systemUTC(), trackPoints);
        return gen.write(size, limit, batch);
    }

    private static Sized measure(int size, Path log, Generator.Written w, long bytes, long events, int batch) {
        Clock clock = Clock.systemUTC();
        long t0 = System.nanoTime();
        FileEventLog file = new FileEventLog(log);
        Engine engine = new Engine(file, clock);
        CoreOntologySurface core = new CoreOntologySurface(engine, new Actor("khora:ontology", Optional.empty()));
        engine.register(core, engine.lastPosition() + 1);
        core.ensureSeeded(file);
        Graph graph = new Graph();
        GraphSurface surface = new GraphSurface(graph, engine, new Actor("khora:graph", Optional.empty()));
        engine.register(surface, 1);
        Duration start = Duration.ofNanos(System.nanoTime() - t0);
        System.gc();
        Runtime rt = Runtime.getRuntime();
        long heap = rt.totalMemory() - rt.freeMemory();

        Khora khora = new Khora(engine, new Actor("bench", Optional.empty()), clock, graph, surface::appliedPosition,
                graph, Optional.empty());
        engine.register(khora, engine.lastPosition() + 1);

        String ns = graph.scopeNamed("Nutrition").orElseThrow();
        String fs = graph.scopeNamed("Fitness").orElseThrow();
        String ss = graph.scopeNamed("Sleep").orElseThrow();
        String ws = graph.scopeNamed("Workshop").orElseThrow();
        String ms = graph.scopeNamed("Mountains").orElseThrow();
        String meal = Domains.classIn(graph, "Meal", ns);
        Optional<Instant> from = Optional.of(DAY_START);
        Optional<Instant> to = Optional.of(DAY_START.plus(Duration.ofDays(1)));
        List<QueryRow> rows = new ArrayList<>();
        rows.add(timed(khora, graph, log, "one day of meals",
                new Query.ByType(meal, Optional.of(ns), Optional.of("eaten_at"), from, to)));
        rows.add(timed(khora, graph, log, "one day of nights", new Query.ByType(Domains.classIn(graph, "Night", ss),
                Optional.of(ss), Optional.of("went_to_bed_at"), from, to)));
        rows.add(timed(khora, graph, log, "all exercises", plain(Domains.classIn(graph, "Exercise", fs), fs)));
        rows.add(timed(khora, graph, log, "all cabinets", plain(Domains.classIn(graph, "Cabinet", ws), ws)));
        rows.add(timed(khora, graph, log, "every meal", plain(meal, ns)));
        Query workouts = plain(Domains.classIn(graph, "Workout", fs), fs);
        rows.add(timed(khora, graph, log, "all workouts (after_meal expanded)", workouts));
        Result workoutResult = khora.query(workouts, 0);
        int withMeal = 0;
        int expandedMeals = 0;
        for (Result.Thing t : workoutResult.things()) {
            if (!t.attributes().getOrDefault("after_meal", List.of()).isEmpty()) {
                withMeal++;
                for (Result.Thing e : t.expanded().values()) {
                    if (e.attributes().containsKey("eaten_at")) {
                        expandedMeals++;
                    }
                }
            }
        }
        String workoutNote = workoutResult.things().size() + " workouts, " + withMeal
                + " with after_meal, " + expandedMeals + " of those expanded to a Meal of Nutrition";
        rows.add(timed(khora, graph, log, "all routes", plain(Domains.classIn(graph, "Route", ms), ms)));
        rows.add(timed(khora, graph, log, "all MTB routes (downhill included)",
                plain(Domains.classIn(graph, "MtbRoute", ms), ms)));
        rows.add(timed(khora, graph, log, "all full-suspension bikes (downhill included)",
                plain(Domains.classIn(graph, "FullSuspensionBike", ms), ms)));
        rows.add(timed(khora, graph, log, "all vehicles", plain(Domains.classIn(graph, "Vehicle", ms), ms)));
        rows.add(timed(khora, graph, log, "one day of outings", new Query.ByType(Domains.classIn(graph, "Outing", ms),
                Optional.of(ms), Optional.of("started_at"), from, to)));
        // no number filter in Query: "backpacks over 30 L" is not asked, all backpacks are
        rows.add(timed(khora, graph, log, "all backpacks", plain(Domains.classIn(graph, "Backpack", ms), ms)));
        Query outings = plain(Domains.classIn(graph, "Outing", ms), ms);
        rows.add(timed(khora, graph, log, "outings (after_night expanded)", outings));
        Result outingResult = khora.query(outings, 0);
        int afterNight = 0;
        int expandedNights = 0;
        for (Result.Thing t : outingResult.things()) {
            if (!t.attributes().getOrDefault("after_night", List.of()).isEmpty()) {
                afterNight++;
                for (Result.Thing e : t.expanded().values()) {
                    if (e.attributes().containsKey("went_to_bed_at")) {
                        expandedNights++;
                    }
                }
            }
        }
        String outingNote = outingResult.things().size() + " outings, " + afterNight
                + " with after_night, " + expandedNights + " of those expanded to a Night of Sleep"
                + (afterNight == 0 ? " (the first group's outings have no earlier night)" : "");
        String sessionNote;
        try {
            sessionNote = "resolved to " + graph.classNamed("Session").orElse("(none)");
        } catch (IllegalArgumentException e) {
            sessionNote = "refused: " + e.getMessage();
        }
        return new Sized(size, Optional.empty(), w.records(), w.stoppedAtLimit(), w.took(), bytes, events,
                w.statements(), start, heap, rows, sessionNote, workoutNote, outingNote, batch, Optional.empty());
    }

    private static Query plain(String classId, String scope) {
        return new Query.ByType(classId, Optional.of(scope), Optional.empty(), Optional.empty(), Optional.empty());
    }

    private static QueryRow timed(Khora khora, Graph graph, Path log, String name, Query q) {
        long[] nanos = new long[RUNS];
        long[] inMemory = new long[RUNS];
        for (int i = 0; i < RUNS; i++) {
            long t = System.nanoTime();
            Result.of(graph.answer(q, 0), graph);
            inMemory[i] = System.nanoTime() - t;
        }
        Arrays.sort(inMemory);
        Result result = null;
        long answerBytes = 0;
        for (int i = 0; i < RUNS; i++) {
            long t = System.nanoTime();
            result = khora.query(q, 0);
            nanos[i] = System.nanoTime() - t;
            answerBytes = lastLineBytes(log);
        }
        Arrays.sort(nanos);
        long resultBytes = EventJson.write(result).getBytes(StandardCharsets.UTF_8).length;
        return new QueryRow(name, inMemory[RUNS / 2], nanos[RUNS / 2], result.things().size(), answerBytes, resultBytes);
    }

    /** The bytes of the last line of the file, without its newline: the Answer just logged. */
    private static long lastLineBytes(Path log) {
        try (RandomAccessFile f = new RandomAccessFile(log.toFile(), "r")) {
            long end = f.length() - 1;
            long pos = end - 1;
            while (pos >= 0) {
                f.seek(pos);
                if (f.read() == '\n') {
                    break;
                }
                pos--;
            }
            return end - (pos + 1);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static long lines(Path log) throws IOException {
        long n = 0;
        byte[] buf = new byte[1 << 16];
        try (InputStream in = Files.newInputStream(log)) {
            int r;
            while ((r = in.read(buf)) > 0) {
                for (int i = 0; i < r; i++) {
                    if (buf[i] == '\n') {
                        n++;
                    }
                }
            }
        }
        return n;
    }

    // ---- the Markdown ----

    private static void write(Path results, List<Sized> done, Duration limit) {
        StringBuilder md = new StringBuilder();
        md.append("# Load test results\n\n");
        md.append("## Sizes\n\n");
        md.append("| size | status | records written | write s | records/s | log MB | events | statements |")
                .append(" start s (once) | heap MB after GC |\n");
        md.append("|---|---|---|---|---|---|---|---|---|---|\n");
        for (Sized s : done) {
            if (s.failure().isPresent()) {
                md.append("| ").append(label(s)).append(" | ").append(s.failure().get())
                        .append(" | - | - | - | - | - | - | - | - |\n");
                continue;
            }
            double secs = s.writeTook().toNanos() / 1e9;
            md.append(String.format(Locale.ROOT, "| %s | %s | %d | %.1f | %.0f | %.1f | %d | %d | %.2f | %.0f |%n",
                    label(s),
                    s.stoppedAtLimit() ? "stopped at limit after " + s.written() + " records" : "finished",
                    s.written(), secs, secs > 0 ? s.written() / secs : 0, s.bytes() / 1e6, s.events(),
                    s.statements(), s.start().toNanos() / 1e9, s.heapBytes() / 1e6));
        }
        md.append("\nThe write columns above are for the batch shown in Write rates below.\n");
        md.append("\n## Write rates\n\n");
        md.append("Records per second writing the same size on a fresh log, in groups of `batch` records (one ")
                .append("`assertAll` per domain per group) and, for the 10000 size only, one assert per record ")
                .append("(batch 1, on `<work>/<size>-single/events.jsonl`; `--single-size`, default 10000).\n\n");
        md.append("| batch | size | records written | write s | records/s |\n|---|---|---|---|---|\n");
        for (Sized s : done) {
            if (s.failure().isPresent()) {
                continue;
            }
            double secs = s.writeTook().toNanos() / 1e9;
            md.append(String.format(Locale.ROOT, "| %d | %s | %d | %.1f | %.0f |%n", s.batch(), label(s), s.written(),
                    secs, secs > 0 ? s.written() / secs : 0));
            if (s.single().isPresent()) {
                Single one = s.single().get();
                if (one.failure().isPresent()) {
                    md.append("| 1 | ").append(s.size()).append(" | batch 1: failed (").append(one.failure().get())
                            .append(") | - | - |\n");
                    continue;
                }
                String oneLabel = one.stoppedAtLimit() ? s.size() + " (stopped: " + one.written() + " written)"
                        : Integer.toString(s.size());
                double oneSecs = one.took().toNanos() / 1e9;
                md.append(String.format(Locale.ROOT, "| 1 | %s | %d | %.1f | %.0f |%n", oneLabel, one.written(),
                        oneSecs, oneSecs > 0 ? one.written() / oneSecs : 0));
            }
        }
        md.append("\n## Queries\n\n");
        md.append("A size shown as \"N (stopped: M written)\" hit the write limit: everything in its rows was ")
                .append("measured on M records, not N.\n\n");
        md.append("Both times are the median of ").append(RUNS).append(" runs. Answer bytes: the Answer line in the log. ")
                .append("Result bytes: the same Result as JSON.\n\n");
        md.append("| size | query | graph ms | through the log ms | things | answer bytes | Result bytes |\n");
        md.append("|---|---|---|---|---|---|---|\n");
        for (Sized s : done) {
            for (QueryRow q : s.queries()) {
                md.append(String.format(Locale.ROOT, "| %s | %s | %.2f | %.2f | %d | %d | %d |%n", label(s), q.name(),
                        q.graphNanos() / 1e6, q.medianNanos() / 1e6, q.things(), q.answerBytes(), q.resultBytes()));
            }
        }
        md.append("\n## How the times were measured\n\n");
        md.append("- write: wall time of the asserts (groups of `--batch` records, one `assertAll` per domain per group) through five checked `Khora.forSystem` handles into a ")
                .append("`FileEventLog`, after the ontologies, the 10 exercises, the 5 materials and the Mountains catalog were loaded; ")
                .append("the limit is ").append(limit.toSeconds() % 60 == 0 ? limit.toMinutes() + " minute(s)" : limit.toSeconds() + " seconds")
                .append(" per size, checked before each group.\n");
        md.append("- start: in process, once per size: open the log, a fresh Engine, Graph and GraphSurface, ")
                .append("replay from position 1.\n");
        md.append("- queries, graph ms: median of ").append(RUNS).append(" runs of `graph.answer(q, 0)` plus ")
                .append("`Result.of(answer, graph)` on the replayed graph: the in-memory query and the rebuild of ")
                .append("the result, no log involved.\n");
        md.append("- queries, through the log ms: median of ").append(RUNS).append(" runs through a checked ")
                .append("Khora handle, so each run appends a Read and an Answer to the file log (one fsync each), ")
                .append("measured with the faster log, which appends without reading the file. The log's ")
                .append("size, events and statements were measured before the queries.\n");
        md.append("- heap: used heap after `System.gc()` right after the replay.\n");
        md.append("- events: lines of the log, ontology loads included; statements: attribute tuples of the ")
                .append("record asserts.\n");
        md.append("- the CLI start column is added by `run.sh`, on `written.jsonl`: a copy of the log taken right after ")
                .append("the write, before any query appended to it.\n");
        md.append("\n## Findings\n\n");
        int n = 1;
        md.append(n++).append(". Write rate by size, with batch " + done.stream().filter(d -> d.failure().isEmpty())
                .map(Sized::batch).findFirst().orElse(1) + " (see Write rates for batch 1). Measured: ");
        for (Sized s : done) {
            if (s.failure().isEmpty() && s.writeTook().toNanos() > 0) {
                md.append(String.format(Locale.ROOT, "%d records at %.0f records/s (batch %d), ", s.written(),
                        s.written() / (s.writeTook().toNanos() / 1e9), s.batch()));
            }
        }
        md.append("(write wall time only, the ontology load excluded).\n");
        for (Sized s : done) {
            if (s.stoppedAtLimit()) {
                md.append(n++).append(". Size ").append(label(s)).append(" stopped at the limit after ")
                        .append(s.written()).append(" records (")
                        .append(String.format(Locale.ROOT, "%.0f", s.written() / (s.writeTook().toNanos() / 1e9)))
                        .append(" records/s); everything else was measured on those.\n");
            }
        }
        for (Sized s : done) {
            if (s.failure().isPresent()) {
                md.append(n++).append(". Size ").append(label(s)).append(": ").append(s.failure().get()).append(".\n");
            }
        }
        for (Sized s : done) {
            if (s.failure().isEmpty()) {
                md.append(n++).append(". Session in two scopes, size ").append(label(s))
                        .append(": `graph.classNamed(\"Session\")` ").append(s.sessionNote()).append("\n");
                md.append(n++).append(". Workout query, size ").append(label(s)).append(": ")
                        .append(s.workoutNote()).append(".\n");
                md.append(n++).append(". Outing query, size ").append(label(s)).append(": ")
                        .append(s.outingNote()).append(".\n");
            }
        }
        try {
            Files.createDirectories(results.toAbsolutePath().getParent());
            Files.writeString(results, md.toString());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Path repoRoot() {
        Path p = Path.of("").toAbsolutePath();
        while (p != null && !Files.exists(p.resolve("examples/upper.json"))) {
            p = p.getParent();
        }
        if (p == null) {
            throw new IllegalStateException("not inside the khora repository: no examples/upper.json above "
                    + Path.of("").toAbsolutePath());
        }
        return p;
    }

    /** {@code --sizes 10000,100000 --limit-minutes 15 --batch 1000 --track-points 20 --single-size 10000 --work DIR --out FILE}. */
    public static void main(String[] args) {
        List<Integer> sizes = List.of(10_000, 100_000, 1_000_000);
        double minutes = 15;
        int batch = DEFAULT_BATCH;
        int singleSize = DEFAULT_SINGLE_SIZE;
        int trackPoints = Generator.DEFAULT_TRACK_POINTS;
        Path root = repoRoot();
        Path work = root.resolve("examples/load/build/work");
        Path out = root.resolve("examples/load/build/results.md");
        for (int i = 0; i + 1 < args.length; i += 2) {
            String v = args[i + 1];
            switch (args[i]) {
                case "--sizes" -> sizes = Arrays.stream(v.split(",")).map(String::trim).map(Integer::parseInt).toList();
                case "--single-size" -> singleSize = Integer.parseInt(v);
                case "--batch" -> batch = Integer.parseInt(v);
                case "--track-points" -> trackPoints = Integer.parseInt(v);
                case "--limit-minutes" -> minutes = Double.parseDouble(v);
                case "--work" -> work = Path.of(v).toAbsolutePath();
                case "--out" -> out = Path.of(v).toAbsolutePath();
                default -> {
                    System.err.println("bench: unknown flag " + args[i]);
                    System.exit(2);
                }
            }
        }
        System.exit(run(sizes, Duration.ofMillis((long) (minutes * 60_000)), work, out, System.out, batch, singleSize, trackPoints));
    }
}
