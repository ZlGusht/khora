package khora.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import khora.event.Action.Assert;
import khora.event.Actor;
import khora.event.Emitted;
import khora.event.Event;
import khora.event.EventId;
import khora.event.EventJson;
import khora.event.Identity.Id;
import khora.event.Identity.Temp;
import khora.event.Tuple;
import khora.event.Value.Ref;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CliTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-18T10:00:00Z"), ZoneOffset.UTC);
    private static final String NOTE = "[[\"_:n\"],[\"_:n\",\"kind\",{\"text\":\"Note\"}]]";

    @TempDir
    Path dir;

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    private Path log() {
        return dir.resolve("events.jsonl");
    }

    private Map<String, String> env(boolean withActor) {
        Map<String, String> env = new HashMap<>();
        env.put("KHORA_LOG", log().toString());
        if (withActor) {
            env.put("KHORA_ACTOR", "tester");
        }
        return env;
    }

    private int run(Map<String, String> env, String... args) {
        out.reset();
        err.reset();
        return new Cli(env, CLOCK, new PrintStream(out, true, StandardCharsets.UTF_8),
                        new PrintStream(err, true, StandardCharsets.UTF_8))
                .run(args);
    }

    private String out() {
        return out.toString(StandardCharsets.UTF_8);
    }

    private String err() {
        return err.toString(StandardCharsets.UTF_8);
    }

    @Test
    void assertWithoutActorIsRefused() throws IOException {
        int code = run(env(false), "assert", NOTE);

        assertEquals(2, code);
        assertTrue(err().contains("KHORA_ACTOR"), err());
        assertTrue(!Files.exists(log()) || Files.size(log()) == 0);
    }

    @Test
    void badJsonIsRefusedPlainly() throws IOException {
        int code = run(env(true), "assert", "[[\"_:m\"");

        assertEquals(2, code);
        assertTrue(err().contains("invalid JSON"), err());
        assertFalse(err().contains("\tat "), err());
        assertFalse(err().contains("Exception"), err());
        assertTrue(!Files.exists(log()) || Files.size(log()) == 0);
    }

    @Test
    void logPrintsLinesFrom() {
        assertEquals(0, run(env(true), "assert", NOTE));
        assertEquals(0, run(env(true), "assert", NOTE));

        assertEquals(0, run(env(false), "log", "--from", "2"));

        String[] lines = out().strip().split("\n");
        assertEquals(1, lines.length, out());
        assertTrue(lines[0].startsWith("2 {"), lines[0]);
    }

    @Test
    void logPrintsEachEventWithItsPosition() throws IOException {
        assertEquals(0, run(env(true), "assert", NOTE));
        assertEquals(0, run(env(true), "query", "--kind", "Note"));
        long size = Files.size(log());

        assertEquals(0, run(env(false), "log"));

        String[] lines = out().strip().split("\n");
        assertEquals(3, lines.length, out());
        for (int i = 0; i < lines.length; i++) {
            assertTrue(lines[i].startsWith((i + 1) + " {\""), lines[i]);
        }
        assertEquals(size, Files.size(log()));
    }

    @Test
    void assertPrintsIdAndPosition() {
        assertEquals(0, run(env(true), "assert", NOTE));
        assertTrue(out().strip().matches("[0-9a-f-]{36} 1"), out());
        assertEquals(0, run(env(true), "assert", NOTE));
        assertTrue(out().strip().endsWith(" 2"), out());
    }

    @Test
    void unknownTempIsRefused() throws IOException {
        int code = run(env(true), "assert", "[[\"_:m\",\"contains\",{\"ref\":\"_:x\"}],[\"_:m\"]]");

        assertEquals(2, code);
        assertTrue(err().contains("_:x"), err());
        assertTrue(!Files.exists(log()) || Files.size(log()) == 0);
    }

    @Test
    void unknownCommandAndFlagAreRefused() {
        assertEquals(2, run(env(true), "frobnicate"));
        assertEquals(2, run(env(true)));
        assertEquals(2, run(env(true), "log", "--nope", "1"));
        assertEquals(2, run(env(true), "query", "--kind", "Note", "--from", "2026-12-01"));
    }

    @Test
    void queryBehindAtLeastIsRefused() {
        assertEquals(0, run(env(true), "assert", NOTE));

        assertEquals(2, run(env(true), "query", "--kind", "Note", "--at-least", "99"));
        assertTrue(err().contains("99"), err());
    }

    @Test
    void brokenLogExitsOne() throws IOException {
        Files.writeString(log(), "not json\n");

        assertEquals(1, run(env(false), "log"));
        assertTrue(err().contains("line 1"), err());
        assertFalse(err().contains("\tat "), err());
    }

    @Test
    void unknownStoredIdsAreRefusedAndNothingIsLogged() throws IOException {
        assertEquals(0, run(env(true), "assert", NOTE));
        String note = out().strip().split(" ")[0] + "/0";
        long size = Files.size(log());

        assertEquals(2, run(env(true), "assert", "[[\"_:m\"],[\"_:m\",\"contains\",{\"ref\":\"bogus/0\"}]]"));
        assertTrue(err().contains("bogus/0"), err());
        assertEquals(2, run(env(true), "assert", "[[\"bogus/0\",\"kind\",{\"text\":\"Note\"}]]"));
        assertTrue(err().contains("bogus/0"), err());
        assertEquals(2, run(env(true), "assert", "[[\"bogus/1\",\"retracted\",{\"text\":\"true\"}]]"));
        assertTrue(err().contains("bogus/1"), err());
        // A thing id is not a statement id, and a statement id is not a thing id.
        assertEquals(2, run(env(true), "assert", "[[\"" + note + "\",\"retracted\",{\"text\":\"true\"}]]"));
        assertEquals(2, run(env(true), "assert", "[[\"" + note.replace("/0", "/1") + "\",\"label\",{\"text\":\"x\"}]]"));
        // A create names a new thing.
        assertEquals(2, run(env(true), "assert", "[[\"" + note + "\"]]"));
        assertEquals(size, Files.size(log()));
    }

    @Test
    void retractedOnANewThingIsRefused() throws IOException {
        assertEquals(2, run(env(true), "assert", "[[\"_:n\"],[\"_:n\",\"retracted\",{\"text\":\"true\"}]]"));
        assertTrue(err().contains("retracted"), err());
        assertTrue(!Files.exists(log()) || Files.size(log()) == 0);
    }

    @Test
    void aValueIsReplacedByRetractAndAssert() throws IOException {
        assertEquals(0, run(env(true), "assert",
                "[[\"_:m\"],[\"_:m\",\"kind\",{\"text\":\"Meal\"}],[\"_:m\",\"grams\",{\"number\":100}]]"), err());
        String event = out().strip().split(" ")[0];

        assertEquals(0, run(env(true), "assert", "[[\"" + event + "/2\",\"retracted\",{\"text\":\"true\"}]]"), err());
        assertEquals(0, run(env(true), "assert", "[[\"" + event + "/0\",\"grams\",{\"number\":120}]]"), err());
        assertEquals(0, run(env(true), "query", "--kind", "Meal"), err());

        com.fasterxml.jackson.databind.JsonNode things = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(out()).get("things");
        assertEquals(1, things.size(), out());
        assertEquals(event + "/0", things.get(0).get("id").asText(), out());
        com.fasterxml.jackson.databind.JsonNode grams = things.get(0).get("attributes").get("grams");
        assertEquals(1, grams.size(), out());
        assertEquals(120, grams.get(0).get("number").intValue(), out());
    }

    @Test
    void anEventTheGraphRefusesDoesNotBreakTheLog() throws IOException {
        Event bad = new Event(EventId.next(), Optional.empty(), Optional.empty(), Optional.empty(),
                new Emitted(new Actor("x", Optional.empty()), new Assert(List.of(new Tuple(
                        new Temp("_:m"), Optional.of("contains"), Optional.of(new Ref(new Id("bogus/0"))))))));
        Files.writeString(log(), "{\"v\":1,\"event\":" + EventJson.write(bad) + "}\n");

        assertEquals(0, run(env(true), "assert", NOTE), err());
        assertEquals(0, run(env(true), "query", "--kind", "Note"), err());
        assertTrue(out().contains("\"things\""), out());
        assertEquals(0, run(env(false), "log"), err());
    }

    @Test
    void retractedOnANewThingLeavesTheLogUsable() throws IOException {
        int code = run(env(true), "assert", "[[\"_:n\"],[\"_:n\",\"retracted\",{\"text\":\"true\"}]]");
        assertTrue(code != 1, "code " + code + ": " + err());

        assertEquals(0, run(env(true), "assert", NOTE), err());
        assertEquals(0, run(env(true), "query", "--kind", "Note"), err());
        assertEquals(1, things(out()), out());
        assertEquals(0, run(env(false), "log"), err());
    }

    @Test
    void anUnusableLogPathIsAUserError() throws IOException {
        Map<String, String> env = env(true);
        env.put("KHORA_LOG", dir.toString());
        assertEquals(2, run(env, "log"), err());
        assertEquals(2, run(env, "assert", NOTE), err());

        Path file = dir.resolve("plain");
        Files.writeString(file, "x");
        env.put("KHORA_LOG", file.resolve("events.jsonl").toString());
        assertEquals(2, run(env, "query", "--kind", "Note"), err());
        assertFalse(err().contains("\tat "), err());
    }

    /** The number of things in a printed query result. */
    private static int things(String result) throws IOException {
        return new com.fasterxml.jackson.databind.ObjectMapper().readTree(result).get("things").size();
    }
}
