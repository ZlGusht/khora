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
import khora.event.Action;
import khora.event.Event;
import khora.engine.LoggedEvent;
import khora.event.Query;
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

    private static List<String> lines(Path log) throws Exception {
        return Files.readAllLines(log).stream()
                .map(l -> l.replaceAll("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}", "ID"))
                .toList();
    }

    @Test
    void writesTheMixInOrder() {
        Generator gen = Generator.open(ROOT, dir.resolve("a.jsonl"), CLOCK);
        Generator.Written w = gen.write(20, Duration.ofMinutes(1));
        assertEquals(20, w.records());
        assertEquals(20, w.events());
        assertFalse(w.stoppedAtLimit());
        assertTrue(w.statements() > 20);
        Graph g = gen.graph();
        assertEquals(10, count(g, "Night", "Sleep"));
        assertEquals(4, count(g, "Meal", "Nutrition"));
        assertEquals(4, count(g, "Workout", "Fitness"));
        assertEquals(2, count(g, "Project", "Workshop"));
        assertEquals(10, count(g, "Exercise", "Fitness"));
        assertEquals(5, count(g, "Material", "Workshop"));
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
    void everySecondWorkoutFollowsAMeal() throws Exception {
        Path log = dir.resolve("a.jsonl");
        Generator.open(ROOT, log, CLOCK).write(40, Duration.ofMinutes(1));
        int workouts = 0;
        int after = 0;
        for (LoggedEvent logged : new FileEventLog(log).readFrom(1)) {
            Event e = logged.event();
            if (e.body().action() instanceof Action.Assert a
                    && a.tuples().stream().anyMatch(t -> t.attribute().equals(Optional.of("started_at")))) {
                workouts++;
                if (a.tuples().stream().anyMatch(t -> t.attribute().equals(Optional.of("after_meal")))) {
                    after++;
                    assertEquals(0, workouts % 2);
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
