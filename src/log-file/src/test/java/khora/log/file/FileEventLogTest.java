package khora.log.file;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import khora.engine.LoggedEvent;
import khora.event.Action;
import khora.event.Actor;
import khora.event.Emitted;
import khora.event.Event;
import khora.event.EventId;
import khora.event.EventJson;
import khora.event.Identity;
import khora.event.Query;
import khora.event.Tuple;
import khora.event.Value;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FileEventLogTest {

    @TempDir
    Path dir;

    @Test
    void positionsAreLineNumbersFromOne() {
        FileEventLog log = new FileEventLog(dir.resolve("a/b/events.jsonl"));

        assertEquals(0, log.lastPosition());
        assertEquals(1, log.append(event()));
        assertEquals(2, log.append(event()));
        assertEquals(3, log.append(event()));
        assertEquals(3, log.lastPosition());
    }

    @Test
    void survivesReopening() {
        Path file = dir.resolve("events.jsonl");
        FileEventLog first = new FileEventLog(file);
        Event a = event();
        Event b = event();
        first.append(a);
        first.append(b);

        FileEventLog reopened = new FileEventLog(file);

        assertEquals(List.of(new LoggedEvent(1, a), new LoggedEvent(2, b)), reopened.readFrom(1));
        assertEquals(List.of(new LoggedEvent(2, b)), reopened.readFrom(2));
        assertEquals(List.of(), reopened.readFrom(3));
        assertEquals(2, reopened.lastPosition());
    }

    @Test
    void everyLineCarriesVersion2() throws IOException {
        Path file = dir.resolve("events.jsonl");
        FileEventLog log = new FileEventLog(file);
        Event a = event();
        log.append(a);
        log.append(event());

        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);

        assertEquals(2, lines.size());
        ObjectMapper mapper = new ObjectMapper();
        for (String line : lines) {
            JsonNode node = mapper.readTree(line);
            assertEquals(2, node.get("v").intValue());
            assertTrue(node.get("event").isObject(), "event is embedded as an object");
        }
        assertEquals(mapper.readTree(EventJson.write(a)), mapper.readTree(lines.getFirst()).get("event"));
    }

    @Test
    void unknownVersionIsRefused() throws IOException {
        Path file = dir.resolve("events.jsonl");
        FileEventLog log = new FileEventLog(file);
        log.append(event());
        Files.writeString(
                file,
                "{\"v\":1,\"event\":" + EventJson.write(event()) + "}\n",
                StandardCharsets.UTF_8,
                java.nio.file.StandardOpenOption.APPEND);

        LogVersionException e = assertThrows(LogVersionException.class, () -> log.readFrom(1));

        assertTrue(e.getMessage().contains("line 2"), e.getMessage());
        assertTrue(e.getMessage().contains(
                "unknown version 1: this log was written in another format; delete it (Disposable log)"), e.getMessage());
    }

    @Test
    void brokenLastLineIsNamed() throws IOException {
        Path file = dir.resolve("events.jsonl");
        FileEventLog log = new FileEventLog(file);
        log.append(event());
        log.append(event());
        String full = "{\"v\":2,\"event\":" + EventJson.write(event()) + "}";
        Files.writeString(
                file,
                full.substring(0, full.length() / 2),
                StandardCharsets.UTF_8,
                java.nio.file.StandardOpenOption.APPEND);

        LogFormatException e = assertThrows(LogFormatException.class, () -> log.readFrom(1));

        assertTrue(e.getMessage().contains("line 3"), e.getMessage());
    }

    @Test
    void appendAfterCutOffLastLineIsRefusedAndLeavesTheFileAlone() throws IOException {
        Path file = dir.resolve("events.jsonl");
        FileEventLog log = new FileEventLog(file);
        log.append(event());
        String full = "{\"v\":2,\"event\":" + EventJson.write(event()) + "}";
        Files.writeString(file, full.substring(0, full.length() / 2), StandardCharsets.UTF_8,
                java.nio.file.StandardOpenOption.APPEND);
        byte[] before = Files.readAllBytes(file);

        LogFormatException e = assertThrows(LogFormatException.class, () -> log.append(event()));

        assertTrue(e.getMessage().contains("line 2"), e.getMessage());
        assertTrue(e.getMessage().contains("cut off"), e.getMessage());
        assertArrayEquals(before, Files.readAllBytes(file));
    }

    @Test
    void secondLogOnTheSameFileSeesTheFirstsAppends() {
        Path file = dir.resolve("events.jsonl");
        FileEventLog first = new FileEventLog(file);
        Event a = event();
        Event b = event();
        first.append(a);
        first.append(b);

        FileEventLog second = new FileEventLog(file);
        assertEquals(2, second.lastPosition());
        Event c = event();
        assertEquals(3, second.append(c));

        assertEquals(List.of(new LoggedEvent(1, a), new LoggedEvent(2, b), new LoggedEvent(3, c)), second.readFrom(1));
        assertEquals(List.of(new LoggedEvent(3, c)), first.readFrom(3));
        assertEquals(4, first.append(event()));
    }

    @Test
    void readFromZeroStartsAtOneAndPastTheEndIsEmpty() {
        FileEventLog log = new FileEventLog(dir.resolve("events.jsonl"));
        Event a = event();
        Event b = event();
        log.append(a);
        log.append(b);

        assertEquals(List.of(new LoggedEvent(1, a), new LoggedEvent(2, b)), log.readFrom(0));
        assertEquals(List.of(), log.readFrom(3));
        assertEquals(List.of(), log.readFrom(100));
    }

    @Test
    void lineWithoutVersionIsRefused() throws IOException {
        Path file = dir.resolve("events.jsonl");
        FileEventLog log = new FileEventLog(file);
        log.append(event());
        Files.writeString(file, "{\"event\":" + EventJson.write(event()) + "}\n", StandardCharsets.UTF_8,
                java.nio.file.StandardOpenOption.APPEND);

        LogFormatException e = assertThrows(LogFormatException.class, () -> log.readFrom(1));

        assertTrue(e.getMessage().contains("line 2"), e.getMessage());
        assertTrue(e.getMessage().contains("\"v\""), e.getMessage());
    }

    @Test
    void numbersKeepTheirExactForm() {
        Path file = dir.resolve("events.jsonl");
        Event a = new Event(
                EventId.next(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                new Emitted(
                        new Actor("tester", Optional.empty()),
                        new Action.Assert(List.of(
                                number("_:a", "1.50"), number("_:b", "12345678901234567890.000000000001")))));
        new FileEventLog(file).append(a);

        assertEquals(List.of(new LoggedEvent(1, a)), new FileEventLog(file).readFrom(1));
    }

    @Test
    void appendDoesNotReadTheWholeFile() {
        FileEventLog log = new FileEventLog(dir.resolve("events.jsonl"));
        log.append(event());
        long afterFirst = log.bytesReadForCounting();

        for (int i = 0; i < 100; i++) {
            log.append(event());
        }

        assertEquals(afterFirst, log.bytesReadForCounting(), "appends on one instance count nothing again");
        assertEquals(101, log.lastPosition());
        assertEquals(afterFirst, log.bytesReadForCounting(), "lastPosition counts nothing again either");
    }

    @Test
    void twoInstancesAlternate() {
        Path file = dir.resolve("events.jsonl");
        FileEventLog first = new FileEventLog(file);
        FileEventLog second = new FileEventLog(file);
        List<Event> written = new java.util.ArrayList<>();

        for (int i = 0; i < 10; i++) {
            Event a = event();
            Event b = event();
            assertEquals(2L * i + 1, first.append(a));
            assertEquals(2L * i + 2, second.append(b));
            written.add(a);
            written.add(b);
        }

        assertEquals(20, first.lastPosition());
        assertEquals(20, second.lastPosition());
        List<LoggedEvent> expected = new java.util.ArrayList<>();
        for (int i = 0; i < written.size(); i++) {
            expected.add(new LoggedEvent(i + 1, written.get(i)));
        }
        assertEquals(expected, first.readFrom(1));
        assertEquals(expected, second.readFrom(1));
    }

    @Test
    void cutOffAfterCachingIsRefused() throws IOException {
        Path file = dir.resolve("events.jsonl");
        FileEventLog log = new FileEventLog(file);
        log.append(event());
        log.append(event());
        assertEquals(2, log.lastPosition());
        String full = "{\"v\":2,\"event\":" + EventJson.write(event()) + "}";
        Files.writeString(file, full.substring(0, full.length() / 2), StandardCharsets.UTF_8,
                java.nio.file.StandardOpenOption.APPEND);
        byte[] before = Files.readAllBytes(file);

        assertEquals(3, log.lastPosition(), "a cut-off last line still counts");
        LogFormatException e = assertThrows(LogFormatException.class, () -> log.append(event()));

        assertTrue(e.getMessage().contains("line 3"), e.getMessage());
        assertTrue(e.getMessage().contains("cut off"), e.getMessage());
        assertArrayEquals(before, Files.readAllBytes(file));
        LogFormatException broken = assertThrows(LogFormatException.class, () -> log.readFrom(1));
        assertTrue(broken.getMessage().contains("line 3"), broken.getMessage());
    }

    @Test
    void shrunkFileIsRefused() throws IOException {
        Path file = dir.resolve("events.jsonl");
        FileEventLog log = new FileEventLog(file);
        log.append(event());
        log.append(event());
        long was = Files.size(file);
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        Files.writeString(file, lines.getFirst() + "\n", StandardCharsets.UTF_8);
        long now = Files.size(file);
        byte[] before = Files.readAllBytes(file);

        LogFormatException e = assertThrows(LogFormatException.class, () -> log.append(event()));

        assertEquals("the log file shrank: was " + was + " bytes, now " + now, e.getMessage());
        assertArrayEquals(before, Files.readAllBytes(file));
        LogFormatException last = assertThrows(LogFormatException.class, log::lastPosition);
        assertEquals("the log file shrank: was " + was + " bytes, now " + now, last.getMessage());
    }

    @Test
    void readsLineByLine() throws IOException {
        Path file = dir.resolve("events.jsonl");
        Event a = event();
        String line = "{\"v\":2,\"event\":" + EventJson.write(a) + "}\n";
        Files.writeString(file, line.repeat(10_000), StandardCharsets.UTF_8);
        FileEventLog log = new FileEventLog(file);

        List<LoggedEvent> all = log.readFrom(1);

        assertEquals(10_000, all.size());
        for (int i = 0; i < all.size(); i++) {
            assertEquals(new LoggedEvent(i + 1, a), all.get(i));
        }
        assertEquals(List.of(new LoggedEvent(9_999, a), new LoggedEvent(10_000, a)), log.readFrom(9_999));
        long counted = log.bytesReadForCounting();
        assertEquals(10_000, log.lastPosition());
        assertEquals(counted, log.bytesReadForCounting(), "readFrom left the count cached");
        assertEquals(10_001, log.append(event()));
    }

    @Test
    void offsetsAreLong() {
        long base = Integer.MAX_VALUE + 10L;
        byte[] chunk = "ab\ncde\nfg".getBytes(StandardCharsets.UTF_8);

        FileEventLog.LineScan scan = FileEventLog.scanLines(chunk, chunk.length, base);

        assertEquals(2, scan.lines());
        assertEquals(base + 7, scan.endOfLastLine());
        FileEventLog.LineScan none = FileEventLog.scanLines(chunk, 2, base);
        assertEquals(0, none.lines());
        assertEquals(-1, none.endOfLastLine());
    }

    @Test
    void appendAllWritesConsecutiveLines() throws IOException {
        Path file = dir.resolve("events.jsonl");
        FileEventLog log = new FileEventLog(file);
        Event a = event();
        log.append(a);
        Event b = event();
        Event c = event();
        Event d = event();

        assertEquals(2, log.appendAll(List.of(b, c, d)));

        assertEquals(4, log.lastPosition());
        assertEquals(4, Files.readAllLines(file, StandardCharsets.UTF_8).size());
        assertEquals(
                List.of(new LoggedEvent(1, a), new LoggedEvent(2, b), new LoggedEvent(3, c), new LoggedEvent(4, d)),
                new FileEventLog(file).readFrom(1));
        assertEquals(5, log.append(event()));
    }

    @Test
    void appendAllForcesOnce() {
        FileEventLog log = new FileEventLog(dir.resolve("events.jsonl"));
        log.append(event());
        long before = log.forces();
        long counted = log.bytesReadForCounting();

        log.appendAll(List.of(event(), event(), event(), event(), event()));

        assertEquals(before + 1, log.forces());
        assertEquals(counted, log.bytesReadForCounting(), "the cache stays right after a group write");
    }

    @Test
    void appendAllOfNothingWritesNothing() throws IOException {
        Path file = dir.resolve("events.jsonl");
        FileEventLog log = new FileEventLog(file);
        log.append(event());
        byte[] before = Files.readAllBytes(file);
        long forces = log.forces();

        assertEquals(2, log.appendAll(List.of()));

        assertArrayEquals(before, Files.readAllBytes(file));
        assertEquals(forces, log.forces());
        assertEquals(1, log.lastPosition());
    }

    @Test
    void appendAllAfterAnotherInstanceAppended() {
        Path file = dir.resolve("events.jsonl");
        FileEventLog first = new FileEventLog(file);
        FileEventLog second = new FileEventLog(file);
        Event a = event();
        Event b = event();
        Event c = event();
        Event d = event();
        Event e = event();

        assertEquals(1, first.append(a));
        assertEquals(2, second.appendAll(List.of(b, c)));
        assertEquals(4, first.appendAll(List.of(d, e)));

        List<LoggedEvent> all = List.of(new LoggedEvent(1, a), new LoggedEvent(2, b), new LoggedEvent(3, c),
                new LoggedEvent(4, d), new LoggedEvent(5, e));
        assertEquals(all, first.readFrom(1));
        assertEquals(all, second.readFrom(1));
        assertEquals(6, second.append(event()));
    }

    @Test
    void appendAllAfterCutOffLastLineIsRefusedAndLeavesTheFileAlone() throws IOException {
        Path file = dir.resolve("events.jsonl");
        FileEventLog log = new FileEventLog(file);
        log.append(event());
        String full = "{\"v\":2,\"event\":" + EventJson.write(event()) + "}";
        Files.writeString(file, full.substring(0, full.length() / 2), StandardCharsets.UTF_8,
                java.nio.file.StandardOpenOption.APPEND);
        byte[] before = Files.readAllBytes(file);

        LogFormatException e = assertThrows(LogFormatException.class, () -> log.appendAll(List.of(event(), event())));

        assertTrue(e.getMessage().contains("line 2"), e.getMessage());
        assertTrue(e.getMessage().contains("cut off"), e.getMessage());
        assertArrayEquals(before, Files.readAllBytes(file));
    }

    private static Tuple number(String temp, String digits) {
        return new Tuple(
                new Identity.Temp(temp), Optional.of("amount"), Optional.of(new Value.Number(new BigDecimal(digits))));
    }

    private static Event event() {
        return new Event(
                EventId.next(),
                Optional.empty(),
                Optional.of(Instant.parse("2026-12-18T10:00:00Z")),
                Optional.empty(),
                new Emitted(
                        new Actor("tester", Optional.empty()),
                        new Action.Read(new Query.ByType("thing", Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty()))));
    }
}
