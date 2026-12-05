package khora.query.neo4j;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import khora.events.AcceptedAction;
import khora.events.Assertion;
import khora.events.Assertion.Literal;
import khora.events.Assertion.Ref;
import khora.events.Assertion.Value;
import khora.events.Basic;
import khora.events.Event;
import khora.events.Identity;
import khora.events.json.Json;
import khora.events.log.InMemoryEventLog;
import org.junit.jupiter.api.Test;

/**
 * What the datastore keeps: entities, and each statement about them as a relationship to a value
 * or to another thing. No events.
 */
class GraphShapeTest {
    private static final Identity NAME = Identity.named("name");
    private static final Identity BUDGET = Identity.named("budget");
    private static final Identity PROJECT = Identity.named("project");

    @Test
    void anEntityIsANodeAndEachStatementARelationship() {
        var log = new InMemoryEventLog();
        var first = event(List.of(), Assertion.entity(), Assertion.of(Identity.local(0), NAME, text("Kitchen")),
                Assertion.of(Identity.local(0), BUDGET, new Literal(new Json.Int(300))));
        var kitchen = Identity.of(first.id(), 0);
        var second = event(List.of(first),
                Assertion.entity(), Assertion.of(Identity.local(0), NAME, text("Tile")),
                Assertion.of(Identity.local(0), PROJECT, new Ref(kitchen)));
        var tile = Identity.of(second.id(), 0);
        log.append(List.of(first, second));
        var store = Neo4jTestServer.empty();
        store.catchUp(log);

        assertEquals(sorted(List.of(thing("entity", kitchen), thing("entity", tile),
                statement(Identity.of(first.id(), 1), kitchen, NAME, text("Kitchen")),
                statement(Identity.of(first.id(), 2), kitchen, BUDGET, new Literal(new Json.Int(300))),
                statement(Identity.of(second.id(), 1), tile, NAME, text("Tile")),
                statement(Identity.of(second.id(), 2), tile, PROJECT, new Ref(kitchen)))),
                sorted(store.snapshot().rows()));
        assertEquals(Map.of("Entity", 2L, "Progress", 1L, "Thing", 2L, "Value", 3L, "relationships", 4L), store.shape());
    }

    @Test
    void aRetractionDeletesWhatItsTargetAssertedAndStaysAsAStatement() {
        var log = new InMemoryEventLog();
        var first = event(List.of(), Assertion.entity(), Assertion.of(Identity.local(0), NAME, text("Kitchen")),
                Assertion.entity(), Assertion.of(Identity.local(2), PROJECT, new Ref(Identity.local(0))));
        var kitchen = Identity.of(first.id(), 0);
        var name = Identity.of(first.id(), 1);
        var tile = Identity.of(first.id(), 2);
        var project = Identity.of(first.id(), 3);
        var second = event(List.of(first), Assertion.retraction(name), Assertion.retraction(project),
                Assertion.retraction(tile));
        log.append(List.of(first, second));
        var store = Neo4jTestServer.empty();
        store.catchUp(log);

        assertEquals(sorted(List.of(thing("entity", kitchen), thing("thing", name), thing("thing", tile),
                thing("thing", project),
                statement(Identity.of(second.id(), 0), name, Basic.RETRACTED, text("true")),
                statement(Identity.of(second.id(), 1), project, Basic.RETRACTED, text("true")),
                statement(Identity.of(second.id(), 2), tile, Basic.RETRACTED, text("true")))),
                sorted(store.snapshot().rows()));
        assertEquals(Map.of("Entity", 1L, "Progress", 1L, "Thing", 4L, "Value", 3L, "relationships", 3L), store.shape());
    }

    private static List<String> sorted(List<String> rows) {
        return rows.stream().sorted().toList();
    }

    private static String thing(String type, Identity id) {
        return Json.Obj.of(Map.of("type", new Json.Str(type), "id", new Json.Str(id.value()))).canonical();
    }

    private static String statement(Identity id, Identity thing, Identity attribute, Value value) {
        return Json.Obj.of(Map.of("type", new Json.Str("statement"), "statement", new Json.Str(id.value()),
                "thing", new Json.Str(thing.value()), "attribute", new Json.Str(attribute.value()),
                "value", Assertion.valueJson(value))).canonical();
    }

    private static Event event(List<Event> causes, Assertion... tuples) {
        return Event.create(causes.stream().map(Event::id).toList(), 1000 + causes.size(), Optional.empty(),
                new AcceptedAction(GeneratedLog.BY, Assertion.action(tuples)));
    }

    private static Literal text(String s) {
        return new Literal(new Json.Str(s));
    }
}
