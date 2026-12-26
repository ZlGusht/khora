package khora.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import khora.event.Action.Answer;
import khora.event.Identity.Id;
import khora.event.Result.Thing;
import khora.event.Value.Number;
import khora.event.Value.Ref;
import khora.event.Value.Text;
import org.junit.jupiter.api.Test;

class ResultTest {

    private final Map<String, Statement> stored = new LinkedHashMap<>();
    private final Statements statements = id -> Optional.ofNullable(stored.get(id));

    private void store(String id, String subject, String attribute, Value value) {
        stored.put(id, new Statement(id, subject, attribute, value));
    }

    private static Ref ref(String id) {
        return new Ref(new Id(id));
    }

    @Test
    void rebuildsThingsInOrderWithAttributesGrouped() {
        store("a/1", "a/0", "name", new Text("first"));
        store("a/2", "a/0", "grams", new Number(new BigDecimal("5")));
        store("a/3", "a/0", "name", new Text("second"));
        store("b/1", "b/0", "name", new Text("other"));

        Result result = Result.of(new Answer(4, List.of("b/0", "a/0"), List.of("b/1", "a/1", "a/2", "a/3")), statements);

        assertEquals(List.of(
                new Thing("b/0", Map.of("name", List.of(new Text("other"))), Map.of()),
                new Thing("a/0", Map.of(
                        "name", List.of(new Text("first"), new Text("second")),
                        "grams", List.of(new Number(new BigDecimal("5")))), Map.of())),
                result.things());
        assertEquals(List.of("name", "grams"), List.copyOf(result.things().get(1).attributes().keySet()));
    }

    @Test
    void expandsRefTargetsOneLevel() {
        store("a/1", "a/0", "contains", ref("b/0"));
        store("a/2", "a/0", "contains", ref("c/0"));
        store("b/1", "b/0", "name", new Text("b"));
        store("b/2", "b/0", "next", ref("d/0"));

        // b/0 is both matched and a ref target of a/0; c/0 has no listed statements.
        Result result = Result.of(new Answer(9, List.of("a/0", "b/0"), List.of("a/1", "a/2", "b/1", "b/2")), statements);

        Thing b = new Thing("b/0", Map.of("name", List.of(new Text("b")), "next", List.of(ref("d/0"))), Map.of());
        Thing a = result.things().get(0);
        assertEquals(Map.of("b/0", b, "c/0", new Thing("c/0", Map.of(), Map.of())), a.expanded());
        assertEquals(List.of("b/0", "c/0"), List.copyOf(a.expanded().keySet()));
        Thing bMatched = result.things().get(1);
        assertEquals(Map.of("d/0", new Thing("d/0", Map.of(), Map.of())), bMatched.expanded());
    }

    @Test
    void selfReferenceExpandsOnce() {
        store("a/1", "a/0", "same_as", ref("a/0"));

        Result result = Result.of(new Answer(1, List.of("a/0"), List.of("a/1")), statements);

        Thing inner = new Thing("a/0", Map.of("same_as", List.of(ref("a/0"))), Map.of());
        assertEquals(List.of(new Thing("a/0", Map.of("same_as", List.of(ref("a/0"))), Map.of("a/0", inner))),
                result.things());
    }

    @Test
    void missingStatementIsRefused() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> Result.of(new Answer(1, List.of("x/0"), List.of("x/1")), statements));

        assertEquals("statement x/1 is not known", e.getMessage());
    }

    @Test
    void statementListedTwiceIsRefused() {
        store("a/1", "a/0", "name", new Text("a"));

        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> Result.of(new Answer(1, List.of("a/0"), List.of("a/1", "a/1")), statements));

        assertEquals("statement a/1 is listed twice", e.getMessage());
    }

    @Test
    void statementOfAThingTheAnswerDoesNotReturnIsRefused() {
        store("a/1", "a/0", "name", new Text("a"));
        store("b/1", "b/0", "name", new Text("b"));

        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> Result.of(new Answer(1, List.of("a/0"), List.of("a/1", "b/1")), statements));

        assertEquals("statement b/1 is about b/0, which the answer neither matched nor expanded", e.getMessage());
    }
}
