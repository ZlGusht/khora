package khora.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class OatmealScenarioTest {

    private static final ZoneId ZONE = ZoneId.of("Europe/Sofia");

    /** The oatmeal assert: a meal at 08:00Z containing 100 g of oats. */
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

    @TempDir
    Path dir;

    private static Clock at(String localDateTime) {
        return Clock.fixed(LocalDateTime.parse(localDateTime).atZone(ZONE).toInstant(), ZONE);
    }

    @Test
    void whatDidIEatYesterday() throws Exception {
        Map<String, String> env = Map.of(
                "KHORA_LOG", dir.resolve("events.jsonl").toString(),
                "KHORA_ACTOR", "agent:test",
                "KHORA_ON_BEHALF_OF", "Ic");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        PrintStream o = new PrintStream(out, true, StandardCharsets.UTF_8);
        PrintStream e = new PrintStream(err, true, StandardCharsets.UTF_8);

        String ontology = Path.of(getClass().getResource("/test-ontology.json").toURI()).toString();
        assertEquals(0, new Cli(env, at("2026-12-14T09:00"), o, e).run("assert", "--file", ontology), err.toString());
        assertEquals(0, new Cli(env, at("2026-12-14T09:00"), o, e).run("assert", OATMEAL), err.toString());
        out.reset();

        int code = new Cli(env, at("2026-12-15T09:00"), o, e)
                .run("query", "--type", "Meal", "--time-attr", "eaten_at", "--from", "2026-12-14", "--to", "2026-12-15", "--json");

        assertEquals(0, code, err.toString());
        JsonNode result = new ObjectMapper().readTree(out.toString(StandardCharsets.UTF_8));
        JsonNode things = result.get("things");
        assertEquals(1, things.size());
        JsonNode meal = things.get(0);
        assertEquals(100, meal.get("attributes").get("grams").get(0).get("number").intValue());
        String contains = meal.get("attributes").get("contains").get(0).get("ref").asText();
        JsonNode oats = meal.get("expanded").get(contains);
        assertEquals("Oats", oats.get("attributes").get("label").get(0).get("text").asText());
    }
}
