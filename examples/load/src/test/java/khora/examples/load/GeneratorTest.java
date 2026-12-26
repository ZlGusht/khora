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

    @Test
    void stopsAtTheLimit() {
        Generator gen = Generator.open(ROOT, dir.resolve("a.jsonl"), CLOCK);
        Generator.Written w = gen.write(1_000_000, Duration.ofMillis(200));
        assertTrue(w.stoppedAtLimit());
        assertTrue(w.records() < 1_000_000);
        assertTrue(w.records() > 0);
    }
}
