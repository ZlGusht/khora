package khora.graph;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import khora.event.Action.Assert;
import khora.event.Actor;
import khora.event.Emitted;
import khora.event.Event;
import khora.event.EventId;
import khora.event.Identity.Id;
import khora.event.Identity.Temp;
import khora.event.Query.ByKind;
import khora.event.Query.RelatedTo;
import khora.event.Result;
import khora.event.Result.Thing;
import khora.event.Tuple;
import khora.event.Value;
import khora.event.Value.InstantValue;
import khora.event.Value.Ref;
import khora.event.Value.Text;
import org.junit.jupiter.api.Test;

class GraphTest {

    static final Actor ME = new Actor("test", Optional.empty());

    private final Graph graph = new Graph();

    /** The oatmeal assert: a meal at 08:00 containing 100 g of oats. */
    static Event oatmeal() {
        return assertOf(List.of(
                create("_:meal"),
                tuple("_:meal", "kind", new Text("Meal")),
                tuple("_:meal", "eaten_at", new InstantValue(Instant.parse("2026-12-14T08:00:00Z"))),
                tuple("_:meal", "contains", new Ref(new Temp("_:oats"))),
                tuple("_:meal", "grams", new Value.Number(new BigDecimal(100))),
                create("_:oats"),
                tuple("_:oats", "kind", new Text("Product")),
                tuple("_:oats", "label", new Text("Oats"))));
    }

    static Event assertOf(List<Tuple> tuples) {
        return new Event(
                EventId.next(), Optional.empty(), Optional.empty(), Optional.empty(), new Emitted(ME, new Assert(tuples)));
    }

    static Tuple create(String temp) {
        return new Tuple(new Temp(temp), Optional.empty(), Optional.empty());
    }

    static Tuple tuple(String temp, String attribute, Value value) {
        return new Tuple(new Temp(temp), Optional.of(attribute), Optional.of(value));
    }

    private static ByKind meals(String from, String to) {
        return new ByKind(
                "Meal", Optional.of("eaten_at"), Optional.of(Instant.parse(from)), Optional.of(Instant.parse(to)));
    }

    private static ByKind allMeals() {
        return new ByKind("Meal", Optional.empty(), Optional.empty(), Optional.empty());
    }

    @Test
    void byKindFindsTheMeal() {
        Event e = oatmeal();
        graph.apply(e);

        Result r = graph.query(allMeals());

        assertEquals(1, r.things().size());
        Thing meal = r.things().getFirst();
        assertEquals(e.id() + "/0", meal.id());
        assertEquals(List.of(new Text("Meal")), meal.attributes().get("kind"));
        assertEquals(List.of(new Ref(new Id(e.id() + "/5"))), meal.attributes().get("contains"));
        assertEquals(List.of(new Value.Number(new BigDecimal(100))), meal.attributes().get("grams"));
    }

    @Test
    void timeRangeIsHalfOpen() {
        graph.apply(oatmeal());

        assertEquals(1, graph.query(meals("2026-12-14T00:00:00Z", "2026-12-15T00:00:00Z")).things().size());
        assertEquals(0, graph.query(meals("2026-12-13T00:00:00Z", "2026-12-14T08:00:00Z")).things().size());
        assertEquals(1, graph.query(meals("2026-12-14T08:00:00Z", "2026-12-14T08:00:01Z")).things().size());
    }

    @Test
    void openEndedRangeIsUnbounded() {
        graph.apply(oatmeal());

        ByKind fromOnly = new ByKind(
                "Meal", Optional.of("eaten_at"), Optional.of(Instant.parse("2026-12-14T00:00:00Z")), Optional.empty());
        ByKind toOnly = new ByKind(
                "Meal", Optional.of("eaten_at"), Optional.empty(), Optional.of(Instant.parse("2026-12-14T00:00:00Z")));

        assertEquals(1, graph.query(fromOnly).things().size());
        assertEquals(0, graph.query(toOnly).things().size());
    }

    @Test
    void refsExpandOneLevel() {
        Event e = oatmeal();
        graph.apply(e);

        Thing meal = graph.query(allMeals()).things().getFirst();

        String oatsId = e.id() + "/5";
        assertEquals(Map.of(oatsId, new Thing(
                        oatsId,
                        Map.of("kind", List.of(new Text("Product")), "label", List.of(new Text("Oats"))),
                        Map.of())),
                meal.expanded());
    }

    @Test
    void relatedToFollowsAttribute() {
        Event e = oatmeal();
        graph.apply(e);

        Result r = graph.query(new RelatedTo(e.id() + "/0", "contains"));

        assertEquals(1, r.things().size());
        Thing oats = r.things().getFirst();
        assertEquals(e.id() + "/5", oats.id());
        assertEquals(List.of(new Text("Oats")), oats.attributes().get("label"));
    }

    @Test
    void retractedStatementDisappears() {
        Event e = oatmeal();
        graph.apply(e);

        graph.apply(assertOf(List.of(
                new Tuple(new Id(e.id() + "/2"), Optional.of("retracted"), Optional.of(new Text("true"))))));

        assertEquals(0, graph.query(meals("2026-12-14T00:00:00Z", "2026-12-15T00:00:00Z")).things().size());
        Result all = graph.query(allMeals());
        assertEquals(1, all.things().size());
        assertEquals(null, all.things().getFirst().attributes().get("eaten_at"));
        assertEquals(null, all.things().getFirst().attributes().get("retracted"));
    }

    @Test
    void retractedKindLeavesTheKindIndex() {
        Event e = oatmeal();
        graph.apply(e);

        graph.apply(assertOf(List.of(
                new Tuple(new Id(e.id() + "/1"), Optional.of("retracted"), Optional.of(new Text("true"))))));

        assertEquals(0, graph.query(allMeals()).things().size());
    }

    @Test
    void laterAssertAddsToAnExistingThing() {
        Event e = oatmeal();
        graph.apply(e);
        String mealId = e.id() + "/0";

        graph.apply(assertOf(List.of(new Tuple(new Id(mealId), Optional.of("note"), Optional.of(new Text("warm"))))));

        assertEquals(List.of(new Text("warm")), graph.query(allMeals()).things().getFirst().attributes().get("note"));
    }

    @Test
    void unknownTempNameIsRejected() {
        Event bad = assertOf(List.of(
                create("_:a"),
                tuple("_:a", "kind", new Text("Orphan")),
                tuple("_:a", "contains", new Ref(new Temp("_:nowhere")))));

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> graph.apply(bad));
        assertTrue(e.getMessage().contains("_:nowhere"), e.getMessage());
        assertEquals(0, graph.query(new ByKind("Orphan", Optional.empty(), Optional.empty(), Optional.empty()))
                .things().size());
        assertFalse(graph.hasThing(bad.id() + "/0"));
    }

    @Test
    void retractingAnUnknownStatementIsRefused() {
        Event e = oatmeal();
        graph.apply(e);
        Event bad = assertOf(List.of(
                new Tuple(new Id(e.id() + "/99"), Optional.of("retracted"), Optional.of(new Text("true")))));

        IllegalArgumentException refusal = assertThrows(IllegalArgumentException.class, () -> graph.apply(bad));

        assertTrue(refusal.getMessage().contains(e.id() + "/99"), refusal.getMessage());
        assertEquals(1, graph.query(meals("2026-12-14T00:00:00Z", "2026-12-15T00:00:00Z")).things().size());
    }

    @Test
    void thingWithoutTheTimeAttributeIsOutsideEveryRange() {
        Event e = assertOf(List.of(create("_:snack"), tuple("_:snack", "kind", new Text("Meal"))));
        graph.apply(e);

        assertEquals(0, graph.query(meals("2000-01-01T00:00:00Z", "2100-01-01T00:00:00Z")).things().size());
        ByKind openRange = new ByKind("Meal", Optional.of("eaten_at"), Optional.empty(), Optional.empty());
        assertEquals(0, graph.query(openRange).things().size());
        assertEquals(List.of(e.id() + "/0"),
                graph.query(allMeals()).things().stream().map(Thing::id).toList());
    }

    @Test
    void knowsItsThingsAndStatements() {
        Graph g = new Graph();
        Event e = oatmeal();
        g.apply(e);

        assertTrue(g.hasThing(e.id() + "/0"));
        assertTrue(g.hasThing(e.id() + "/5"));
        assertFalse(g.hasThing(e.id() + "/1"));
        assertFalse(g.hasThing("bogus/0"));
        assertTrue(g.hasStatement(e.id() + "/1"));
        assertFalse(g.hasStatement(e.id() + "/0"));
        assertFalse(g.hasStatement("bogus/1"));
    }
}
