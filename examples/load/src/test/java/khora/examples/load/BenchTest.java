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
        assertEquals(13, queries.size());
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
        long eventsColumn = Long.parseLong(lines.stream().filter(l -> l.startsWith("| 200 | finished")).findFirst()
                .orElseThrow().split("\\|")[7].trim());
        assertEquals(eventsColumn, Files.readAllLines(tmp.resolve("200/written.jsonl")).size());
        assertTrue(Files.size(tmp.resolve("200/events.jsonl")) > Files.size(tmp.resolve("200/written.jsonl")));
        assertTrue(lines.stream().anyMatch(l -> l.contains("Session")));
        assertTrue(lines.stream().anyMatch(l -> l.matches(".*, [1-9][0-9]* of those expanded to a Meal.*")), "no expanded meal");
        assertTrue(lines.stream().anyMatch(l -> l.contains("of those expanded to a Meal")));
    }

    @Test
    void theSingleSizeReportsBothWriteRates() throws Exception {
        Path results = tmp.resolve("r.md");
        Bench.run(List.of(200), Duration.ofMinutes(5), tmp, results, new PrintStream(new ByteArrayOutputStream()), 100, 200);
        List<String> lines = Files.readAllLines(results);
        assertTrue(Files.exists(tmp.resolve("200-single/events.jsonl")));
        assertTrue(lines.stream().anyMatch(l -> l.startsWith("| 100 | 200 |")), lines.toString());
        assertTrue(lines.stream().anyMatch(l -> l.startsWith("| 1 | 200 |")), lines.toString());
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

    @Test
    void everyTableShowsTheRecordsActuallyWritten() throws Exception {
        Path results = tmp.resolve("r.md");
        Bench.run(List.of(1_000_000), Duration.ofMillis(300), tmp, results,
                new PrintStream(new ByteArrayOutputStream()));
        List<String> lines = Files.readAllLines(results);
        String label = Files.readString(tmp.resolve("1000000/label.txt")).trim();
        assertTrue(label.matches("1000000 \\(stopped: [1-9][0-9]* written\\)"), label);
        assertTrue(lines.stream().anyMatch(l -> l.startsWith("| " + label + " | every meal | ")), "Queries row");
        assertTrue(lines.stream().anyMatch(l -> l.startsWith("| " + label + " | stopped at limit")), "Sizes row");
        assertTrue(lines.stream().anyMatch(l -> l.contains("size " + label)), "findings");
    }

    private static final List<String> MOUNTAIN_ROWS = List.of("all routes", "all MTB routes (downhill included)",
            "all full-suspension bikes (downhill included)", "all vehicles", "one day of outings", "all backpacks",
            "outings (after_night expanded)");

    private List<List<String>> mountainQueryRows(int size) throws Exception {
        Path results = tmp.resolve("r.md");
        assertEquals(0, Bench.run(List.of(size), Duration.ofMinutes(1), tmp, results,
                new PrintStream(new ByteArrayOutputStream())));
        return Files.readAllLines(results).stream().filter(l -> l.startsWith("| " + size + " | ") && !l.contains("finished"))
                .map(l -> List.of(l.substring(1, l.length() - 1).split("\\|")))
                .map(c -> c.stream().map(String::trim).toList()).toList();
    }

    @Test
    void mountainQueriesAreReported() throws Exception {
        List<List<String>> rows = mountainQueryRows(240);
        for (String name : MOUNTAIN_ROWS) {
            assertTrue(rows.stream().anyMatch(q -> q.get(1).equals(name)), name + " in " + rows);
        }
        assertTrue(rows.stream().noneMatch(q -> q.get(1).equals("routes imported from Komoot")));
    }

    @Test
    void allRoutesCountsTheCatalogAndOwnRoutes() throws Exception {
        List<List<String>> rows = mountainQueryRows(240);
        // safe: only an own route's tuple has this attribute; the ontology load writes "from_track" as a label text and an identity, not as an attribute
        long own = Files.readAllLines(tmp.resolve("240/written.jsonl")).stream()
                .filter(l -> l.contains("\"attribute\":\"from_track\"")).count();
        assertTrue(own > 0, "own routes in the log");
        List<String> all = rows.stream().filter(q -> q.get(1).equals("all routes")).findFirst().orElseThrow();
        assertEquals(40 + own, Long.parseLong(all.get(4)));
    }

    @Test
    void mtbIncludesDownhill() throws Exception {
        List<List<String>> rows = mountainQueryRows(240);
        List<String> mtb = rows.stream().filter(q -> q.get(1).equals("all MTB routes (downhill included)")).findFirst()
                .orElseThrow();
        assertTrue(Long.parseLong(mtb.get(4)) >= 20, mtb.toString());
    }

    @Test
    void trackPointsPerTrackFollowTheFlag() throws Exception {
        Path results = tmp.resolve("r.md");
        assertEquals(0, Bench.run(List.of(240), Duration.ofMinutes(1), tmp, results,
                new PrintStream(new ByteArrayOutputStream()), 1, 10_000, 3));
        List<String> lines = Files.readAllLines(tmp.resolve("240/written.jsonl"));
        long tracks = lines.stream().filter(l -> l.contains("\"attribute\":\"tracked_by\"")).count();
        long points = lines.stream().filter(l -> l.contains("\"attribute\":\"in_track\"")).mapToLong(l -> {
            long n = 0;
            for (int i = l.indexOf("\"attribute\":\"in_track\""); i >= 0; i = l.indexOf("\"attribute\":\"in_track\"", i + 1)) {
                n++;
            }
            return n;
        }).sum();
        assertTrue(tracks > 0);
        assertEquals(3 * tracks, points);
    }
}
