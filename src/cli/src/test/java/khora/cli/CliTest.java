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
import khora.ontology.Core;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CliTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-18T10:00:00Z"), ZoneOffset.UTC);
    private static final String NOTE = "[[\"_:n\"],[\"_:n\",\"type\",{\"class\":\"Note\"}]]";

    /** The test ontology (test resources); its Meal class is made by tuple 11. */
    private static final Path ONTOLOGY = resource("/test-ontology.json");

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
        return run(CLOCK, env, args);
    }

    private int run(Clock clock, Map<String, String> env, String... args) {
        out.reset();
        err.reset();
        return new Cli(env, clock, new PrintStream(out, true, StandardCharsets.UTF_8),
                        new PrintStream(err, true, StandardCharsets.UTF_8))
                .run(args);
    }

    private String out() {
        return out.toString(StandardCharsets.UTF_8);
    }

    private String err() {
        return err.toString(StandardCharsets.UTF_8);
    }

    private static Path resource(String name) {
        try {
            return Path.of(CliTest.class.getResource(name).toURI());
        } catch (java.net.URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Loads the test ontology and returns its event id. */
    private String loadOntology() {
        assertEquals(0, run(env(true), "assert", "--file", ONTOLOGY.toString()), err());
        return out().strip().split(" ")[0];
    }

    /** The number of lines in the log file; 0 when it does not exist. */
    private long lines() throws IOException {
        return Files.exists(log()) ? Files.readAllLines(log()).size() : 0;
    }

    /** The log holds the core seed and nothing else. */
    private void assertOnlySeed() throws IOException {
        List<String> lines = Files.readAllLines(log());
        assertEquals(1, lines.size(), String.join("\n", lines));
        assertTrue(lines.getFirst().contains(Core.SEED_ID.toString()), lines.getFirst());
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
        loadOntology();
        assertEquals(0, run(env(true), "assert", NOTE));
        assertEquals(0, run(env(true), "assert", NOTE));

        assertEquals(0, run(env(false), "log", "--from", "4"));

        String[] lines = out().strip().split("\n");
        assertEquals(1, lines.length, out());
        assertTrue(lines[0].startsWith("4 {"), lines[0]);
    }

    @Test
    void logPrintsEachEventWithItsPosition() throws IOException {
        loadOntology();
        assertEquals(0, run(env(true), "assert", NOTE));
        assertEquals(0, run(env(true), "query", "--type", "Note"));
        long size = Files.size(log());

        assertEquals(0, run(env(false), "log"));

        // The seed, the ontology, the note, the read and its answer.
        String[] lines = out().strip().split("\n");
        assertEquals(5, lines.length, out());
        for (int i = 0; i < lines.length; i++) {
            assertTrue(lines[i].startsWith((i + 1) + " {\""), lines[i]);
        }
        assertEquals(size, Files.size(log()));
    }

    @Test
    void assertPrintsIdAndPosition() {
        loadOntology();
        assertEquals(0, run(env(true), "assert", NOTE));
        assertTrue(out().strip().matches("[0-9a-f-]{36} 3"), out());
        assertEquals(0, run(env(true), "assert", NOTE));
        assertTrue(out().strip().endsWith(" 4"), out());
    }

    @Test
    void unknownTempIsRefused() throws IOException {
        int code = run(env(true), "assert", "[[\"_:m\",\"contains\",{\"ref\":\"_:x\"}],[\"_:m\"]]");

        assertEquals(2, code);
        assertTrue(err().contains("_:x"), err());
        assertOnlySeed();
    }

    @Test
    void unknownCommandAndFlagAreRefused() {
        assertEquals(2, run(env(true), "frobnicate"));
        assertEquals(2, run(env(true)));
        assertEquals(2, run(env(true), "log", "--nope", "1"));
        assertEquals(2, run(env(true), "query", "--type", "Note", "--from", "2026-12-01"));
        assertEquals(2, run(env(true), "query", "--kind", "Note"));
        assertTrue(err().contains("unknown flag: --kind"), err());
        assertEquals(2, run(env(true), "query", "--related-to", "x/0", "--via", "holds", "--scope", "Test"));
        assertTrue(err().contains("--scope applies to --type only"), err());
    }

    @Test
    void queryBehindAtLeastIsRefused() {
        loadOntology();
        assertEquals(0, run(env(true), "assert", NOTE));

        assertEquals(2, run(env(true), "query", "--type", "Note", "--at-least", "99"));
        assertTrue(err().contains("99"), err());
    }

    /** Labels resolve after the --at-least check, so a graph behind it fails on that, not on the label. */
    @Test
    void atLeastIsCheckedBeforeTheTypeLabelResolves() {
        loadOntology();
        loadOntology();

        assertEquals(2, run(env(true), "query", "--type", "Meal", "--at-least", "99"));
        assertTrue(err().contains("needs at least 99"), err());
        assertFalse(err().contains("ambiguous class label"), err());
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
        loadOntology();
        assertEquals(0, run(env(true), "assert", NOTE));
        String note = out().strip().split(" ")[0] + "/0";
        long size = Files.size(log());

        assertEquals(2, run(env(true), "assert", "[[\"_:m\"],[\"_:m\",\"contains\",{\"ref\":\"bogus/0\"}]]"));
        assertTrue(err().contains("bogus/0"), err());
        assertEquals(2, run(env(true), "assert", "[[\"bogus/0\",\"label\",{\"text\":\"Note\"}]]"));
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
        assertOnlySeed();
    }

    @Test
    void aValueIsReplacedByRetractAndAssert() throws IOException {
        loadOntology();
        assertEquals(0, run(env(true), "assert",
                "[[\"_:m\"],[\"_:m\",\"type\",{\"class\":\"Meal\"}],[\"_:m\",\"grams\",{\"number\":100}]]"), err());
        String event = out().strip().split(" ")[0];

        assertEquals(0, run(env(true), "assert", "[[\"" + event + "/2\",\"retracted\",{\"text\":\"true\"}]]"), err());
        assertEquals(0, run(env(true), "assert", "[[\"" + event + "/0\",\"grams\",{\"number\":120}]]"), err());
        assertEquals(0, run(env(true), "query", "--type", "Meal", "--json"), err());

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
        loadOntology();
        Files.writeString(log(), "{\"v\":2,\"event\":" + EventJson.write(bad) + "}\n",
                java.nio.file.StandardOpenOption.APPEND);

        assertEquals(0, run(env(true), "assert", NOTE), err());
        assertEquals(0, run(env(true), "query", "--type", "Note", "--json"), err());
        assertTrue(out().contains("\"things\""), out());
        assertEquals(0, run(env(false), "log"), err());
    }

    @Test
    void retractedOnANewThingLeavesTheLogUsable() throws IOException {
        loadOntology();
        int code = run(env(true), "assert", "[[\"_:n\"],[\"_:n\",\"retracted\",{\"text\":\"true\"}]]");
        assertTrue(code != 1, "code " + code + ": " + err());

        assertEquals(0, run(env(true), "assert", NOTE), err());
        assertEquals(0, run(env(true), "query", "--type", "Note", "--json"), err());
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
        assertEquals(2, run(env, "query", "--type", "Note"), err());
        assertFalse(err().contains("\tat "), err());
    }

    // ---- readable output and help ----

    /** A meal at 08:00Z containing 100 g of oats; the oats are labelled. */
    private static final String OATMEAL = """
            [["_:meal"],
             ["_:meal", "type", {"class": "Meal"}],
             ["_:meal", "eaten_at", {"instant": "2026-12-14T08:00:00Z"}],
             ["_:meal", "contains", {"ref": "_:oats"}],
             ["_:meal", "grams", {"number": 100}],
             ["_:oats"],
             ["_:oats", "type", {"class": "Product"}],
             ["_:oats", "label", {"text": "Oats"}]]
            """;

    @Test
    void queryPrintsReadableTextByDefault() {
        Clock sofia = Clock.fixed(Instant.parse("2026-12-15T07:00:00Z"), java.time.ZoneId.of("Europe/Sofia"));
        loadOntology();
        assertEquals(0, run(sofia, env(true), "assert", OATMEAL), err());
        String event = out().strip().split(" ")[0];

        assertEquals(0, run(sofia, env(true), "query", "--type", "Meal"), err());

        assertEquals(String.join("\n",
                event + "/0  Meal",
                "  eaten_at: 2026-12-14 10:00",
                "  contains: Oats (" + event + "/5)",
                "  grams: 100",
                ""), out().replace(System.lineSeparator(), "\n"));
    }

    @Test
    void queryTextSeparatesThingsAndNamesRefsWithoutLabel() {
        loadOntology();
        assertEquals(0, run(env(true), "assert", """
                [["_:a"], ["_:a", "type", {"class": "Box"}], ["_:a", "type", {"class": "Crate"}],
                 ["_:a", "holds", {"ref": "_:b"}], ["_:a", "holds", {"ref": "_:c"}],
                 ["_:a", "weight", {"number": 1.50}],
                 ["_:b"], ["_:b", "type", {"class": "Item"}], ["_:b", "label", {"text": "Bolt"}],
                 ["_:c"], ["_:c", "type", {"class": "Item"}],
                 ["_:d"], ["_:d", "type", {"class": "Box"}]]
                """), err());
        String e = out().strip().split(" ")[0];

        assertEquals(0, run(env(true), "query", "--type", "Box"), err());

        assertEquals(String.join("\n",
                e + "/0  Box, Crate",
                "  holds: Bolt (" + e + "/6), " + e + "/9",
                "  weight: 1.50",
                "",
                e + "/11  Box",
                ""), out().replace(System.lineSeparator(), "\n"));
    }

    @Test
    void queryJsonFlagPrintsJson() throws IOException {
        loadOntology();
        assertEquals(0, run(env(true), "assert", NOTE), err());

        assertEquals(0, run(env(true), "query", "--type", "Note", "--json"), err());

        assertEquals(1, out().strip().split("\n").length, out());
        assertEquals(1, things(out()), out());
    }

    @Test
    void queryWithNoMatchesSaysNothingFound() {
        loadOntology();
        assertEquals(0, run(env(true), "query", "--type", "Note"), err());

        assertEquals("nothing found", out().strip());
    }

    @Test
    void aClassLabelNothingHasIsAUserError() throws IOException {
        assertEquals(2, run(env(true), "query", "--type", "Nope"));

        assertTrue(err().contains("khora: no class has the label Nope"), err());
        assertEquals("", out());
        assertOnlySeed();
    }

    @Test
    void aScopeLabelNothingHasIsAUserError() throws IOException {
        loadOntology();
        long before = lines();

        assertEquals(2, run(env(true), "query", "--type", "Note", "--scope", "Nope"));

        assertTrue(err().contains("khora: no scope has the label Nope"), err());
        assertEquals("", out());
        assertEquals(before, lines());
    }

    @Test
    void aUserErrorPointsToHelpInsteadOfPrintingUsage() {
        assertEquals(2, run(env(true), "query", "--kind", "Note"));

        assertTrue(err().contains("khora: unknown flag: --kind"), err());
        assertTrue(err().contains(Cli.HELP_HINT), err());
        assertFalse(err().contains("usage:"), err());
    }

    /** The README's example, as it stands there: the ontology file, then a note. */
    @Test
    void theReadmeExampleIsAccepted() throws IOException {
        Path notes = dir.resolve("notes.json");
        Files.writeString(notes, """
                [["_:Notes"], ["_:Notes", "type", {"class": "Scope"}], ["_:Notes", "label", {"text": "Notes"}],
                 ["_:Note"], ["_:Note", "type", {"class": "Class"}], ["_:Note", "label", {"text": "Note"}],
                 ["_:Note", "member_of", {"ref": "_:Notes"}],
                 ["_:title"], ["_:title", "type", {"class": "Property"}], ["_:title", "label", {"text": "title"}],
                 ["_:title", "domain", {"ref": "_:Note"}], ["_:title", "range", {"class": "Text"}],
                 ["_:title", "member_of", {"ref": "_:Notes"}]]
                """);
        assertEquals(0, run(env(true), "assert", "--file", notes.toString()), err());
        assertEquals(0, run(env(true), "assert",
                "[[\"_:n\"], [\"_:n\", \"type\", {\"class\": \"Note\"}], [\"_:n\", \"title\", {\"text\": \"Hi\"}]]"),
                err());
        assertEquals(0, run(env(true), "query", "--type", "Note", "--scope", "Notes"), err());
        assertEquals("nothing found", out().strip());
        assertEquals(0, run(env(true), "query", "--type", "Note"), err());
        assertTrue(out().contains("title: Hi"), out());
    }

    @Test
    void aClassWithoutMemberOfIsRefused() throws IOException {
        assertEquals(2, run(env(true), "assert",
                "[[\"_:Note\"], [\"_:Note\", \"type\", {\"class\": \"Class\"}], [\"_:Note\", \"label\", {\"text\": \"Note\"}]]"));

        assertTrue(err().contains("assert refused: tuple 0: class or property _:Note needs one member_of"), err());
        assertOnlySeed();
    }

    @Test
    void helpPrintsUsageAndExitsZero() {
        for (String form : List.of("help", "--help")) {
            assertEquals(0, run(env(false), form), err());
            for (String word : List.of("assert", "--file", "query", "--type", "--scope", "log", "help", "--json", "--at-least",
                    "KHORA_ACTOR", "KHORA_ON_BEHALF_OF", "KHORA_LOG", "exit codes")) {
                assertTrue(out().contains(word), form + " lacks " + word + ":\n" + out());
            }
            assertEquals("", err());
        }
    }

    @Test
    void noArgumentsPrintsUsageAndExitsTwo() {
        assertEquals(2, run(env(false)));

        assertEquals("", out());
        assertTrue(err().contains(Cli.USAGE), err());
    }

    @Test
    void anUnknownCommandPointsToHelp() {
        assertEquals(2, run(env(false), "frob"));

        assertTrue(err().contains("khora: unknown command: frob"), err());
        assertTrue(err().contains(Cli.HELP_HINT), err());
        assertFalse(err().contains(Cli.USAGE.lines().findFirst().orElseThrow()), err());
    }

    /**
     * No assert reaches the graph refused through the CLI: its pre-checks refuse every case the graph
     * would. So the warning is tested through the method that decides it, with a surface that skipped
     * an event.
     */
    @Test
    void assertWarnsWhenTheGraphSkipsTheEvent() {
        khora.engine.Engine engine = new khora.engine.Engine(new khora.log.file.FileEventLog(log()), CLOCK);
        khora.graph.GraphSurface surface = new khora.graph.GraphSurface(
                new khora.graph.Graph(), engine, new Actor("graph", Optional.empty()));
        engine.register(surface, 1);
        Event bad = new Event(EventId.next(), Optional.empty(), Optional.empty(), Optional.empty(),
                new Emitted(new Actor("x", Optional.empty()), new Assert(List.of(new Tuple(
                        new Temp("_:m"), Optional.of("contains"), Optional.of(new Ref(new Id("bogus/0"))))))));
        Event good = new Event(EventId.next(), Optional.empty(), Optional.empty(), Optional.empty(),
                new Emitted(new Actor("x", Optional.empty()), new Assert(List.of(new Tuple(
                        new Temp("_:n"), Optional.empty(), Optional.empty())))));
        engine.emit(null, bad);
        engine.emit(null, good);
        PrintStream e = new PrintStream(err, true, StandardCharsets.UTF_8);

        err.reset();
        Cli.warnIfSkipped(surface, good.id(), e);
        assertEquals("", err());

        Cli.warnIfSkipped(surface, bad.id(), e);
        assertEquals("warning: the graph skipped this event: " + surface.refused().get(bad.id()),
                err().strip());
    }

    // ---- edge cases ----

    @Test
    void queryRelatedToViaContainsReturnsTheOats() throws IOException {
        loadOntology();
        assertEquals(0, run(env(true), "assert", OATMEAL), err());
        String event = out().strip().split(" ")[0];

        assertEquals(0, run(env(true), "query", "--related-to", event + "/0", "--via", "contains", "--json"), err());

        com.fasterxml.jackson.databind.JsonNode things = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(out()).get("things");
        assertEquals(1, things.size(), out());
        assertEquals(event + "/5", things.get(0).get("id").asText(), out());
        assertEquals("Oats", things.get(0).get("attributes").get("label").get(0).get("text").asText(), out());
    }

    @Test
    void badQueryArgumentsExitTwoNameTheProblemAndLogNothing() throws IOException {
        Map<String, List<String>> cases = Map.of(
                "--from must be a date YYYY-MM-DD: 2026-13-01",
                List.of("query", "--type", "Meal", "--time-attr", "eaten_at", "--from", "2026-13-01"),
                "--type needs a value",
                List.of("query", "--type"),
                "--at-least must be a whole number: abc",
                List.of("query", "--type", "Note", "--at-least", "abc"));

        for (Map.Entry<String, List<String>> c : cases.entrySet()) {
            assertEquals(2, run(env(true), c.getValue().toArray(String[]::new)), c.getValue().toString());
            assertTrue(err().contains("khora: " + c.getKey()), err());
            assertEquals("", out());
            assertTrue(!Files.exists(log()) || Files.size(log()) == 0, c.getValue().toString());
        }
    }

    @Test
    void anEmptyLogPrintsNothingAndQueriesFindNothing() {
        assertEquals(0, run(env(false), "log"), err());
        assertEquals("", out());
        assertEquals("", err());

        assertEquals(0, run(env(true), "query", "--type", "Person", "--json"), err());
        assertEquals("{\"things\":[]}", out().strip());
    }

    @Test
    void logFromPastTheEndPrintsNothing() {
        loadOntology();
        assertEquals(0, run(env(true), "assert", NOTE));
        assertEquals(0, run(env(true), "assert", NOTE));

        assertEquals(0, run(env(false), "log", "--from", "5"), err());
        assertEquals("", out());
        assertEquals("", err());
    }

    @Test
    void theOatmealIsNotInTheNextDay() throws IOException {
        loadOntology();
        assertEquals(0, run(env(true), "assert", OATMEAL), err());

        assertEquals(0, run(env(true), "query", "--type", "Meal", "--time-attr", "eaten_at",
                "--from", "2026-12-15", "--to", "2026-12-16", "--json"), err());
        assertEquals(0, things(out()), out());

        assertEquals(0, run(env(true), "query", "--type", "Meal", "--time-attr", "eaten_at",
                "--from", "2026-12-14", "--to", "2026-12-15", "--json"), err());
        assertEquals(1, things(out()), out());
    }

    // ---- the core seed and ontologies ----

    @Test
    void firstRunSeedsTheCore() throws IOException {
        assertEquals(0, run(env(true), "query", "--type", "Class", "--json"), err());

        assertEquals(0, run(env(false), "log"), err());
        String first = out().strip().split("\n")[0];
        assertTrue(first.startsWith("1 {\"id\":\"" + Core.SEED_ID + "\""), first);
        assertTrue(first.contains("\"khora:ontology\""), first);
    }

    @Test
    void aRestartDoesNotSeedAgain() throws IOException {
        loadOntology();
        assertEquals(0, run(env(true), "assert", NOTE), err());

        String seed = "\"id\":\"" + Core.SEED_ID + "\"";
        assertEquals(1, Files.readAllLines(log()).stream().filter(l -> l.contains(seed)).count());
        assertTrue(Files.readAllLines(log()).getFirst().contains(seed));
    }

    @Test
    void logInThePreviousFormatIsRefusedWithDisposableLogMessage() throws IOException {
        Event old = new Event(EventId.next(), Optional.empty(), Optional.empty(), Optional.empty(),
                new Emitted(new Actor("x", Optional.empty()), new Assert(List.of(new Tuple(
                        new Temp("_:n"), Optional.empty(), Optional.empty())))));
        Files.writeString(log(), "{\"v\":1,\"event\":" + EventJson.write(old) + "}\n");

        assertEquals(2, run(env(true), "query", "--type", "Note"));
        assertTrue(err().contains("unknown version 1: this log was written in another format; delete it (Disposable log)"),
                err());
        assertFalse(err().contains("\tat "), err());
    }

    @Test
    void logWithoutTheSeedIsRefusedWithDisposableLogMessage() throws IOException {
        Event old = new Event(EventId.next(), Optional.empty(), Optional.empty(), Optional.empty(),
                new Emitted(new Actor("x", Optional.empty()), new Assert(List.of(new Tuple(
                        new Temp("_:n"), Optional.empty(), Optional.empty())))));
        Files.writeString(log(), "{\"v\":2,\"event\":" + EventJson.write(old) + "}\n");
        long size = Files.size(log());

        assertEquals(2, run(env(true), "assert", NOTE));
        assertTrue(err().contains("Disposable log"), err());
        assertTrue(err().contains(log().toString()), err());
        assertFalse(err().contains("\tat "), err());
        assertEquals(2, run(env(true), "query", "--type", "Note"));
        assertTrue(err().contains("Disposable log"), err());
        assertEquals(size, Files.size(log()));
        // log reads the file only, so it still shows an old log.
        assertEquals(0, run(env(false), "log"), err());
    }

    @Test
    void assertFileLoadsAnOntology() throws IOException {
        assertEquals(0, run(env(true), "assert", "--file", ONTOLOGY.toString()), err());
        assertTrue(out().strip().matches("[0-9a-f-]{36} 2"), out());

        assertEquals(0, run(env(true), "query", "--type", "Class", "--scope", "Test", "--json"), err());
        assertEquals(8, things(out()), out());
        assertEquals(0, run(env(true), "query", "--type", "Property", "--scope", "Test", "--json"), err());
        assertEquals(5, things(out()), out());
    }

    @Test
    void assertFileThatCannotBeReadIsAUserError() throws IOException {
        assertEquals(2, run(env(true), "assert", "--file", dir.resolve("missing.json").toString()));
        assertTrue(err().contains("missing.json"), err());
        assertFalse(err().contains("\tat "), err());
        assertEquals(0, lines());
        assertEquals(2, run(env(true), "assert", "--file"));
    }

    @Test
    void classLabelInFileResolves() throws IOException {
        String ontology = loadOntology();

        assertEquals(0, run(env(false), "log", "--from", "2"), err());
        String line = out().strip().split("\n")[0];
        // The Test scope's type is the core Scope class, by id; the label form is not logged.
        assertTrue(line.contains("{\"identity\":\"_:Test\",\"attribute\":\"type\",\"value\":{\"ref\":\""
                + Core.SCOPE + "\"}}"), line);
        assertFalse(line.contains("\"class\""), line);

        assertEquals(0, run(env(true), "assert", NOTE), err());
        assertEquals(0, run(env(true), "query", "--type", "Note", "--json"), err());
        com.fasterxml.jackson.databind.JsonNode type = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(out()).get("things").get(0).get("attributes").get("type").get(0);
        // The Note class is made by tuple 21 of the ontology.
        assertEquals(ontology + "/21", type.get("ref").asText(), out());
    }

    @Test
    void unknownClassLabelIsRefusedAndLogsNothing() throws IOException {
        loadOntology();
        long before = lines();
        Path file = dir.resolve("bad.json");
        Files.writeString(file, "[[\"_:x\"],[\"_:x\",\"type\",{\"class\":\"Nope\"}]]");

        assertEquals(2, run(env(true), "assert", "--file", file.toString()));
        assertTrue(err().contains("tuple 1"), err());
        assertTrue(err().contains("Nope"), err());
        assertEquals(before, lines());
    }

    @Test
    void refusedAssertPrintsReasonAndLogsNothing() throws IOException {
        loadOntology();
        long before = lines();

        int code = run(env(true), "assert", """
                [["_:m"], ["_:m", "type", {"class": "Meal"}], ["_:m", "grams", {"text": "сто"}]]
                """);

        assertEquals(2, code);
        assertEquals("assert refused: tuple 2: grams needs Number", err().strip());
        assertEquals("", out());
        assertEquals(before, lines());
    }

    @Test
    void unknownPropertyIsRefused() throws IOException {
        loadOntology();
        long before = lines();

        assertEquals(2, run(env(true), "assert", """
                [["_:m"], ["_:m", "type", {"class": "Meal"}], ["_:m", "widht", {"number": 3}]]
                """));

        assertEquals("assert refused: tuple 2: unknown property widht for Meal", err().strip());
        assertEquals(before, lines());
    }

    @Test
    void everyRefusalGetsALine() throws IOException {
        loadOntology();
        long before = lines();

        assertEquals(2, run(env(true), "assert", """
                [["_:m"], ["_:m", "type", {"class": "Meal"}],
                 ["_:m", "eaten_at", {"instant": "2026-12-14T08:00:00Z"}],
                 ["_:m", "eaten_at", {"instant": "2026-12-14T09:00:00Z"}],
                 ["_:x"]]
                """));

        String[] lines = err().strip().split("\n");
        assertEquals(2, lines.length, err());
        assertTrue(lines[0].startsWith("assert refused: tuple 3: eaten_at of _:m is over maxCount 1"), err());
        assertTrue(lines[1].startsWith("assert refused: tuple 4: thing _:x has no type"), err());
        assertEquals(before, lines());
    }

    @Test
    void queryBySuperclassFindsSubclassInstances() throws IOException {
        loadOntology();
        assertEquals(0, run(env(true), "assert", OATMEAL), err());
        String event = out().strip().split(" ")[0];

        assertEquals(0, run(env(true), "query", "--type", "Occurrence", "--json"), err());

        com.fasterxml.jackson.databind.JsonNode things = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(out()).get("things");
        assertEquals(1, things.size(), out());
        assertEquals(event + "/0", things.get(0).get("id").asText(), out());
    }

    @Test
    void scopeFiltersTheInstances() throws IOException {
        loadOntology();

        assertEquals(0, run(env(true), "query", "--type", "Class", "--scope", "Core", "--json"), err());
        assertEquals(21, things(out()), out());
        assertEquals(0, run(env(true), "query", "--type", "Class", "--json"), err());
        assertEquals(29, things(out()), out());
    }

    @Test
    void ontologyLoadedTwiceMakesTypeAmbiguous() throws IOException {
        String first = loadOntology();
        String second = loadOntology();

        assertEquals(2, run(env(true), "query", "--type", "Meal"));

        assertTrue(err().contains("ambiguous"), err());
        assertTrue(err().contains(first + "/11"), err());
        assertTrue(err().contains(second + "/11"), err());
        assertEquals("", out());
    }

    @Test
    void textHeaderShowsTypeLabel() {
        loadOntology();
        assertEquals(0, run(env(true), "assert", NOTE), err());
        String event = out().strip().split(" ")[0];

        assertEquals(0, run(env(true), "query", "--type", "Note"), err());

        assertEquals(event + "/0  Note", out().strip());
    }

    /** The number of things in a printed query result. */
    private static int things(String result) throws IOException {
        return new com.fasterxml.jackson.databind.ObjectMapper().readTree(result).get("things").size();
    }
}
