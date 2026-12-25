package khora.examples.nutrition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import khora.cli.Cli;
import khora.engine.LoggedEvent;
import khora.event.Action;
import khora.event.Identity.Id;
import khora.event.Identity.Temp;
import khora.event.Tuple;
import khora.event.Value;
import khora.event.Result;
import khora.log.file.FileEventLog;
import khora.ontology.Core;
import khora.sdk.Receipt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The demo, step by step, on a temp log: the CLI for the ontology and the refusals, the accessor for the meal. */
class DemoTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-14T09:00:00Z"), ZoneOffset.UTC);
    private static final Instant BREAKFAST = Instant.parse("2026-12-14T08:00:00Z");

    @TempDir
    Path dir;

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    @Test
    void demoRunsEndToEnd() {
        Path log = dir.resolve("events.jsonl");

        // 1-2. The first assert seeds the core; then the upper and the Nutrition ontologies.
        assertEquals(0, cli(log, "assert", "--file", Path.of("..", "upper.json").toString()), err());
        assertEquals(Core.SEED_ID, events(log).getFirst().event().id());
        assertEquals(0, cli(log, "assert", "--file", Path.of("ontology.json").toString()), err());

        // 3. The oatmeal, through the generated Meal and Product, as system:nutrition.
        Receipt receipt = MealAccessor.open(log, CLOCK).record("Oats", new BigDecimal("100"), BREAKFAST);
        String meal = MealAccessor.mealId(receipt);
        LoggedEvent recorded = events(log).get((int) receipt.position() - 1);
        assertEquals(receipt.id(), recorded.event().id());
        assertEquals("system:nutrition", recorded.event().body().by().id());
        // Exactly the generated types' tuples, plus the scope the system handle adds to each new thing.
        String ontology = events(log).get(2).event().id().toString();
        assertEquals(List.of(
                create("_:meal"),
                tuple("_:meal", "type", stored(ontology + "/3")),
                tuple("_:meal", "eaten_at", new Value.InstantValue(BREAKFAST)),
                tuple("_:meal", "grams", new Value.Number(new BigDecimal("100"))),
                create("_:product"),
                tuple("_:product", "type", stored(ontology + "/8")),
                tuple("_:product", "label", new Value.Text("Oats")),
                tuple("_:meal", "contains", new Value.Ref(new Temp("_:product"))),
                tuple("_:meal", "member_of", stored(ontology + "/0")),
                tuple("_:product", "member_of", stored(ontology + "/0"))),
                ((Action.Assert) recorded.event().body().action()).tuples());

        // 4-6. Three refusals, each exit 2, each logging nothing.
        int before = events(log).size();
        refused(log, "[[\"" + meal + "\", \"grams\", {\"text\": \"сто\"}]]", "grams needs Number");
        refused(log, "[[\"" + meal + "\", \"widht\", {\"number\": 3}]]", "unknown property widht for Meal");
        refused(log, "[[\"" + meal + "\", \"eaten_at\", {\"instant\": \"2026-12-14T12:00:00Z\"}]]",
                "eaten_at of " + meal + " is over maxCount 1");
        assertEquals(before, events(log).size());

        // 7. Occurrence finds the meal, through subClassOf.
        out.reset();
        assertEquals(0, cli(log, "query", "--type", "Occurrence"), err());
        assertTrue(out().startsWith(meal + "  Meal"), out());
        assertTrue(out().contains("contains: Oats ("), out());

        // The accessor lists the day's meals.
        Result meals = MealAccessor.open(log, CLOCK).meals(LocalDate.of(2026, 12, 14));
        assertEquals(List.of(meal), meals.things().stream().map(Result.Thing::id).toList());
        assertEquals(List.of(), MealAccessor.open(log, CLOCK).meals(LocalDate.of(2026, 12, 15)).things());
    }

    @Test
    void coreSystemIsQueryable() {
        Path log = dir.resolve("events.jsonl");
        assertEquals(0, cli(log, "query", "--type", "Container"), err());
        String text = out();
        List<String> labels = List.of("Khora engine", "Event log", "Graph datastore", "CLI", "SDK",
                "Core ontology", "Scope", "External sources");
        List<String> cards = List.of(text.strip().split("\n\n"));
        assertEquals(labels.size(), cards.size(), text);
        for (String label : labels) {
            assertEquals(1, cards.stream().filter(c -> c.contains("label: " + label + "\n")
                    || c.endsWith("label: " + label)).count(), label + "\n" + text);
        }
        for (String card : cards) {
            assertTrue(card.contains("part_of: Khora ("), card);
        }
    }

    private static Tuple create(String temp) {
        return new Tuple(new Temp(temp), Optional.empty(), Optional.empty());
    }

    private static Tuple tuple(String temp, String attribute, Value v) {
        return new Tuple(new Temp(temp), Optional.of(attribute), Optional.of(v));
    }

    private static Value stored(String id) {
        return new Value.Ref(new Id(id));
    }

    private void refused(Path log, String json, String reason) {
        err.reset();
        assertEquals(2, cli(log, "assert", json), err());
        assertEquals("assert refused: tuple 0: " + reason + "\n", err());
    }

    private int cli(Path log, String... args) {
        Map<String, String> env = Map.of("KHORA_LOG", log.toString(), "KHORA_ACTOR", "Ic");
        return new Cli(env, CLOCK, new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8)).run(args);
    }

    private static List<LoggedEvent> events(Path log) {
        return new FileEventLog(log).readFrom(1);
    }

    private String out() {
        return out.toString(StandardCharsets.UTF_8);
    }

    private String err() {
        return err.toString(StandardCharsets.UTF_8);
    }
}
