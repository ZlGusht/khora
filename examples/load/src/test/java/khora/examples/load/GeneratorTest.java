package khora.examples.load;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import khora.engine.LoggedEvent;
import khora.event.Action;
import khora.event.Identity;
import khora.event.Query;
import khora.event.Tuple;
import khora.event.Value;
import khora.graph.Graph;
import khora.log.file.FileEventLog;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GeneratorTest {

    private static final Path ROOT = Path.of("").toAbsolutePath().getParent().getParent();
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-26T09:00:00Z"), ZoneOffset.UTC);

    @TempDir
    Path dir;

    private static int count(Graph g, String label, String scopeLabel) {
        String scope = g.scopeNamed(scopeLabel).orElseThrow();
        String cls = Domains.classIn(g, label, scope);
        return g.query(new Query.ByType(cls, Optional.of(scope), Optional.empty(), Optional.empty(), Optional.empty()))
                .things().size();
    }

    /** The record asserts of a log: those by a system, after the two up-front creates. */
    private static List<LoggedEvent> records(Path log) {
        return new FileEventLog(log).readFrom(1).stream()
                .filter(e -> e.event().body().by().id().startsWith("system:"))
                .skip(2)
                .toList();
    }

    private static List<Tuple> tuples(LoggedEvent e) {
        return ((Action.Assert) e.event().body().action()).tuples();
    }

    private static long with(LoggedEvent e, String attribute) {
        return tuples(e).stream().filter(t -> t.attribute().equals(Optional.of(attribute))).count();
    }

    private static char kind(LoggedEvent e) {
        if (with(e, "went_to_bed_at") == 1) {
            return 'S';
        }
        if (with(e, "eaten_at") == 1) {
            return 'N';
        }
        if (with(e, "started_at") == 1) {
            return 'F';
        }
        assertEquals(1, with(e, "ordered_at"));
        return 'W';
    }

    private static List<String> lines(Path log) throws Exception {
        return Files.readAllLines(log).stream()
                .map(l -> l.replaceAll("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}", "ID"))
                .toList();
    }

    @Test
    void writesTheMixInOrder() {
        Path log = dir.resolve("a.jsonl");
        Generator gen = Generator.open(ROOT, log, CLOCK);
        Generator.Written w = gen.write(20, Duration.ofMinutes(1));
        assertEquals(20, w.records());
        assertEquals(20, w.events());
        assertFalse(w.stoppedAtLimit());
        Graph g = gen.graph();
        assertEquals(10, count(g, "Night", "Sleep"));
        assertEquals(4, count(g, "Meal", "Nutrition"));
        assertEquals(4, count(g, "Workout", "Fitness"));
        assertEquals(2, count(g, "Project", "Workshop"));
        assertEquals(10, count(g, "Exercise", "Fitness"));
        assertEquals(5, count(g, "Material", "Workshop"));

        List<LoggedEvent> records = records(log);
        assertEquals(20, records.size());
        StringBuilder kinds = new StringBuilder();
        for (int i = 0; i < records.size(); i++) {
            LoggedEvent e = records.get(i);
            char k = kind(e);
            kinds.append(k);
            assertEquals(Optional.of(Instant.parse("2026-01-01T00:00:00Z").plusSeconds(60L * i)),
                    e.event().occurred());
            switch (k) {
                case 'S' -> assertEquals(4, with(e, "phase_kind"));
                case 'N' -> {
                    assertEquals(1, with(e, "contains"));
                    assertEquals(1, with(e, "label"));
                }
                case 'F' -> {
                    assertEquals(3, with(e, "reps"));
                    assertEquals(3, with(e, "of_exercise"));
                }
                default -> assertEquals(6, with(e, "of_material"));
            }
        }
        assertEquals("SNSFSNSFSWSNSFSNSFSW", kinds.toString());
    }

    @Test
    void statementsAreCountedFromTheLoggedTuples() {
        Path log = dir.resolve("a.jsonl");
        Generator gen = Generator.open(ROOT, log, CLOCK);
        Generator.Written w = gen.write(10, Duration.ofMinutes(1));
        long logged = records(log).stream()
                .mapToLong(e -> tuples(e).stream().filter(t -> t.attribute().isPresent()).count()).sum();
        assertEquals(logged, w.statements());
        assertTrue(logged > 0);
        Generator.Written more = gen.write(10, Duration.ofMinutes(1));
        long all = records(log).stream()
                .mapToLong(e -> tuples(e).stream().filter(t -> t.attribute().isPresent()).count()).sum();
        assertEquals(all, w.statements() + more.statements());
    }

    @Test
    void splitWritesEqualOneWrite() throws Exception {
        Path a = dir.resolve("a.jsonl");
        Path b = dir.resolve("b.jsonl");
        Generator split = Generator.open(ROOT, a, CLOCK);
        split.write(5, Duration.ofMinutes(1));
        split.write(5, Duration.ofMinutes(1));
        Generator.open(ROOT, b, CLOCK).write(10, Duration.ofMinutes(1));
        assertEquals(lines(b), lines(a));
    }

    @Test
    void aZeroLimitWritesNothing() {
        Generator.Written w = Generator.open(ROOT, dir.resolve("a.jsonl"), CLOCK).write(10, Duration.ZERO);
        assertEquals(0, w.records());
        assertEquals(0, w.statements());
        assertTrue(w.stoppedAtLimit());
    }

    @Test
    void isDeterministic() throws Exception {
        Path a = dir.resolve("a.jsonl");
        Path b = dir.resolve("b.jsonl");
        Generator.open(ROOT, a, CLOCK).write(50, Duration.ofMinutes(1));
        Generator.open(ROOT, b, CLOCK).write(50, Duration.ofMinutes(1));
        assertEquals(lines(a), lines(b));
    }

    @Test
    void everySecondWorkoutFollowsTheLatestMeal() {
        Path log = dir.resolve("a.jsonl");
        Generator.open(ROOT, log, CLOCK).write(40, Duration.ofMinutes(1));
        String latestMeal = null;
        int workouts = 0;
        int after = 0;
        for (LoggedEvent e : records(log)) {
            char k = kind(e);
            if (k == 'N') {
                latestMeal = e.event().id() + "/0";
            } else if (k == 'F') {
                workouts++;
                List<Tuple> refs = tuples(e).stream()
                        .filter(t -> t.attribute().equals(Optional.of("after_meal"))).toList();
                if (workouts % 2 == 0) {
                    assertEquals(1, refs.size());
                    assertEquals(new Value.Ref(new Identity.Id(latestMeal)), refs.get(0).value().orElseThrow());
                    after++;
                } else {
                    assertEquals(0, refs.size());
                }
            }
        }
        assertEquals(8, workouts);
        assertEquals(4, after);
    }

    /** The records of a log in record order (by occurred instant), whatever order a group put them in. */
    private static List<LoggedEvent> inRecordOrder(Path log) {
        return records(log).stream().sorted(java.util.Comparator.comparing(e -> e.event().occurred().orElseThrow()))
                .toList();
    }

    private static int index(LoggedEvent e) {
        return (int) (java.time.Duration.between(Instant.parse("2026-01-01T00:00:00Z"), e.event().occurred().orElseThrow())
                .toSeconds() / 60);
    }

    @Test
    void batchedWriteMatchesTheMix() {
        Path one = dir.resolve("one.jsonl");
        Path grouped = dir.resolve("grouped.jsonl");
        Generator.open(ROOT, one, CLOCK).write(2000, Duration.ofMinutes(1), 1);
        Generator.Written w = Generator.open(ROOT, grouped, CLOCK).write(2000, Duration.ofMinutes(1), 500);
        assertEquals(2000, w.records());
        assertEquals(2000, w.events());
        assertFalse(w.stoppedAtLimit());
        assertTrue(w.statements() > 0);
        StringBuilder a = new StringBuilder();
        records(one).forEach(e -> a.append(kind(e)));
        StringBuilder b = new StringBuilder();
        List<LoggedEvent> ordered = inRecordOrder(grouped);
        assertEquals(2000, ordered.size());
        for (int i = 0; i < ordered.size(); i++) {
            assertEquals(i, index(ordered.get(i)));
            b.append(kind(ordered.get(i)));
        }
        assertEquals(a.toString(), b.toString());
    }

    @Test
    void batchedAfterMealPointsToAnEarlierGroup() {
        Path log = dir.resolve("a.jsonl");
        Generator.open(ROOT, log, CLOCK).write(2000, Duration.ofMinutes(1), 500);
        List<LoggedEvent> ordered = inRecordOrder(log);
        java.util.Map<String, Integer> mealIndex = new java.util.HashMap<>();
        for (LoggedEvent e : ordered) {
            if (kind(e) == 'N') {
                mealIndex.put(e.event().id() + "/0", index(e));
            }
        }
        int workouts = 0;
        int after = 0;
        for (LoggedEvent e : ordered) {
            if (kind(e) != 'F') {
                continue;
            }
            workouts++;
            int group = index(e) / 500;
            List<Tuple> refs = tuples(e).stream().filter(t -> t.attribute().equals(Optional.of("after_meal")))
                    .toList();
            if (workouts % 2 != 0 || group == 0) {
                assertEquals(0, refs.size(), "workout " + workouts);
                continue;
            }
            assertEquals(1, refs.size(), "workout " + workouts);
            Value.Ref ref = (Value.Ref) refs.get(0).value().orElseThrow();
            int meal = mealIndex.get(((Identity.Id) ref.target()).value());
            assertTrue(meal < group * 500, "meal " + meal + " of workout in group " + group);
            assertTrue(meal >= (group - 1) * 500);
            int latest = mealIndex.values().stream().filter(i -> i < group * 500).max(Integer::compare).orElseThrow();
            assertEquals(latest, meal);
            after++;
        }
        assertTrue(after > 100, "after " + after);
    }

    @Test
    void batchedIsDeterministic() throws Exception {
        Path a = dir.resolve("a.jsonl");
        Path b = dir.resolve("b.jsonl");
        Generator.open(ROOT, a, CLOCK).write(700, Duration.ofMinutes(1), 300);
        Generator.open(ROOT, b, CLOCK).write(700, Duration.ofMinutes(1), 300);
        assertEquals(lines(a), lines(b));
    }

    @Test
    void batchOneIsTheTwoArgumentWrite() throws Exception {
        Path a = dir.resolve("a.jsonl");
        Path b = dir.resolve("b.jsonl");
        Generator.open(ROOT, a, CLOCK).write(50, Duration.ofMinutes(1));
        Generator.open(ROOT, b, CLOCK).write(50, Duration.ofMinutes(1), 1);
        assertEquals(lines(a), lines(b));
    }

    @Test
    void aBatchedWriteStopsAtTheLimitBeforeAGroup() {
        Generator.Written w = Generator.open(ROOT, dir.resolve("a.jsonl"), CLOCK).write(10, Duration.ZERO, 5);
        assertEquals(0, w.records());
        assertTrue(w.stoppedAtLimit());
    }

    @Test
    void stopsAtTheLimit() {
        Generator gen = Generator.open(ROOT, dir.resolve("a.jsonl"), CLOCK);
        Generator.Written w = gen.write(1_000_000, Duration.ofMillis(200));
        assertTrue(w.stoppedAtLimit());
        assertTrue(w.records() < 1_000_000);
        assertTrue(w.records() > 0);
    }
}
