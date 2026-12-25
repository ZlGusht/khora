package khora.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import khora.event.Action.Answer;
import khora.event.Action.Assert;
import khora.event.Action.Read;
import khora.event.Identity.Id;
import khora.event.Identity.Temp;
import khora.event.Query.ByType;
import khora.event.Query.RelatedTo;
import khora.event.Result.Thing;
import khora.event.Value.InstantValue;
import khora.event.Value.Number;
import khora.event.Value.Ref;
import khora.event.Value.Text;
import org.junit.jupiter.api.Test;

class EventJsonTest {

    private static final Instant FROM = Instant.parse("2026-12-01T00:00:00Z");
    private static final Instant TO = Instant.parse("2026-12-02T00:00:00Z");

    @Test
    void roundTripsEveryActionAndValueType() {
        EventId first = EventId.next();
        String meal = first + "/0";
        String product = first + "/4";

        Assert assertion = new Assert(List.of(
                new Tuple(new Temp("_:meal"), Optional.empty(), Optional.empty()),
                new Tuple(new Temp("_:meal"), Optional.of("name"), Optional.of(new Text("Breakfast"))),
                new Tuple(new Temp("_:meal"), Optional.of("grams"), Optional.of(new Number(new BigDecimal("250.5")))),
                new Tuple(new Temp("_:meal"), Optional.of("eaten_at"), Optional.of(new InstantValue(FROM))),
                new Tuple(new Id(product), Optional.of("in_meal"), Optional.of(new Ref(new Temp("_:meal")))),
                new Tuple(new Temp("_:meal"), Optional.of("same_as"), Optional.of(new Ref(new Id(meal))))));
        Read read = new Read(new ByType(
                first + "/9", Optional.of(first + "/8"), Optional.of("eaten_at"), Optional.of(FROM), Optional.of(TO)));
        Thing productThing = new Thing(product, Map.of("name", List.of(new Text("Oats"))), Map.of());
        Answer answer = new Answer(new Result(List.of(new Thing(
                meal,
                Map.of("eaten_at", List.of(new InstantValue(FROM)),
                        "contains", List.of(new Ref(new Id(product)))),
                Map.of(product, productThing)))));

        Actor user = new Actor("user:ic", Optional.empty());
        Actor agent = new Actor("agent:nutrition", Optional.of("user:ic"));
        List<Event> events = List.of(
                new Event(first, Optional.empty(), Optional.of(FROM), Optional.of(TO), new Emitted(user, assertion)),
                new Event(EventId.next(), Optional.of(first), Optional.empty(), Optional.empty(), new Emitted(agent, read)),
                new Event(EventId.next(), Optional.of(first), Optional.of(TO), Optional.empty(), new Emitted(agent, answer)));

        for (Event event : events) {
            assertEquals(event, EventJson.read(EventJson.write(event)));
        }
    }

    @Test
    void numberKeepsScale() {
        Event event = new Event(EventId.next(), Optional.empty(), Optional.empty(), Optional.empty(),
                new Emitted(new Actor("user:ic", Optional.empty()), new Assert(List.of(
                        new Tuple(new Temp("_:x"), Optional.of("grams"), Optional.of(new Number(new BigDecimal("100.0"))))))));

        assertEquals(event, EventJson.read(EventJson.write(event)));
    }

    @Test
    void readsValuesAndWritesResults() throws Exception {
        com.fasterxml.jackson.databind.ObjectMapper m = new com.fasterxml.jackson.databind.ObjectMapper();
        assertEquals(new Text("Oats"), EventJson.readValue(m.readTree("{\"text\":\"Oats\"}")));
        assertEquals(new Ref(new Temp("_:x")), EventJson.readValue(m.readTree("{\"ref\":\"_:x\"}")));
        assertEquals(new InstantValue(FROM), EventJson.readValue(m.readTree("{\"instant\":\"" + FROM + "\"}")));
        org.junit.jupiter.api.Assertions.assertThrows(
                IllegalArgumentException.class, () -> EventJson.readValue(m.readTree("\"Oats\"")));

        Result result = new Result(List.of(new Thing("a/0", Map.of("grams", List.of(new Number(new BigDecimal(100)))), Map.of())));
        assertEquals("{\"things\":[{\"id\":\"a/0\",\"attributes\":{\"grams\":[{\"number\":100}]},\"expanded\":{}}]}",
                EventJson.write(result));
    }

    private static Event eventOf(Action action) {
        return new Event(EventId.next(), Optional.empty(), Optional.empty(), Optional.empty(),
                new Emitted(new Actor("user:ic", Optional.empty()), action));
    }

    @Test
    void relatedToRoundTrips() {
        Event event = eventOf(new Read(new RelatedTo(EventId.next() + "/4", "contains")));

        assertEquals(event, EventJson.read(EventJson.write(event)));
    }

    @Test
    void byTypeRoundTrips() {
        String cls = EventId.next() + "/0";
        String scope = EventId.next() + "/1";
        Event full = eventOf(new Read(
                new ByType(cls, Optional.of(scope), Optional.of("eaten_at"), Optional.of(FROM), Optional.of(TO))));
        String fullJson = EventJson.write(full);

        assertEquals("{\"byType\":{\"type\":\"" + cls + "\",\"scope\":\"" + scope
                        + "\",\"timeAttribute\":\"eaten_at\",\"from\":\"" + FROM + "\",\"to\":\"" + TO + "\"}}",
                fullJson.substring(fullJson.indexOf("{\"byType\""), fullJson.indexOf("}}") + 2));
        assertEquals(full, EventJson.read(fullJson));

        Event bare = eventOf(new Read(
                new ByType(cls, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty())));
        String bareJson = EventJson.write(bare);

        assertEquals("{\"byType\":{\"type\":\"" + cls + "\"}}",
                bareJson.substring(bareJson.indexOf("{\"byType\""), bareJson.indexOf("}}") + 2));
        assertEquals(bare, EventJson.read(bareJson));
    }

    @Test
    void emptyResultAndThingWithoutAttributesRoundTrip() {
        Event empty = eventOf(new Answer(new Result(List.of())));
        Event bare = eventOf(new Answer(new Result(List.of(new Thing("a/0", Map.of(), Map.of())))));

        assertEquals(empty, EventJson.read(EventJson.write(empty)));
        assertEquals(bare, EventJson.read(EventJson.write(bare)));
    }

    private static String validJson() {
        return EventJson.write(eventOf(new Assert(List.of(
                new Tuple(new Temp("_:x"), Optional.of("grams"), Optional.of(new Number(new BigDecimal("5"))))))));
    }

    private static void assertRefused(String json, String... named) {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> EventJson.read(json));
        for (String n : named) {
            assertTrue(e.getMessage().contains(n), "message should name " + n + ": " + e.getMessage());
        }
    }

    @Test
    void readRefusesInvalidJson() {
        assertRefused("{\"id\": ", "not valid JSON");
    }

    @Test
    void readRefusesUnknownActionKey() {
        assertRefused(validJson().replace("\"assert\":", "\"delete\":"),
                "action must be assert, read or answer", "\"delete\"");
    }

    @Test
    void readRefusesMissingRequiredField() {
        assertRefused(validJson().replace("\"body\":", "\"bodyx\":"), "missing \"body\"");
    }

    @Test
    void readRefusesNonNumericNumber() {
        assertRefused(validJson().replace("\"number\":5", "\"number\":\"five\""),
                "number must be a JSON number", "\"five\"");
    }
}
