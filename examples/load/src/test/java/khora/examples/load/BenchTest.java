package khora.examples.load;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BenchTest {

    @TempDir
    Path tmp;

    @Test
    void smallRunWritesATable() throws Exception {
        Path results = tmp.resolve("r.md");
        int code = Bench.run(List.of(200), Duration.ofMinutes(1), tmp, results,
                new PrintStream(new ByteArrayOutputStream()));
        assertEquals(0, code);
        assertTrue(Files.exists(tmp.resolve("200/events.jsonl")));
        List<String> lines = Files.readAllLines(results);
        assertTrue(lines.stream().anyMatch(l -> l.startsWith("| size | status | records written")));
        assertEquals(1, lines.stream().filter(l -> l.startsWith("| 200 | finished")).count());
        List<List<String>> queries = lines.stream().filter(l -> l.startsWith("| 200 | ") && !l.contains("finished"))
                .map(l -> List.of(l.substring(1, l.length() - 1).split("\\|")))
                .map(c -> c.stream().map(String::trim).toList()).toList();
        assertEquals(6, queries.size());
        for (List<String> q : queries) {
            for (int i = 2; i < 7; i++) {
                Double.parseDouble(q.get(i));
            }
        }
        List<String> everyMeal = queries.stream().filter(q -> q.get(1).equals("every meal")).findFirst().orElseThrow();
        assertTrue(Long.parseLong(everyMeal.get(5)) < Long.parseLong(everyMeal.get(6)));
        for (List<String> q : queries) {
            assertTrue(Long.parseLong(q.get(5)) > 0, q.toString());
        }
        assertTrue(lines.stream().anyMatch(l -> l.contains("Session")));
        assertTrue(lines.stream().anyMatch(l -> l.matches(".*, [1-9][0-9]* of those expanded to a Meal.*")), "no expanded meal");
        assertTrue(lines.stream().anyMatch(l -> l.contains("of those expanded to a Meal")));
    }

    @Test
    void aSizeThatStopsAtTheLimitSaysSo() throws Exception {
        Path results = tmp.resolve("r.md");
        Bench.run(List.of(1_000_000), Duration.ofMillis(300), tmp, results,
                new PrintStream(new ByteArrayOutputStream()));
        String md = Files.readString(results);
        assertTrue(md.contains("stopped at limit after"), md);
        assertTrue(md.contains("every meal"), md);
    }
}
