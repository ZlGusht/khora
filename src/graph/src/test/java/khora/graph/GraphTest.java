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
import java.util.Set;
import java.util.UUID;
import khora.event.Action.Assert;
import khora.event.Actor;
import khora.event.Emitted;
import khora.event.Event;
import khora.event.EventId;
import khora.event.Identity.Id;
import khora.event.Identity.Temp;
import khora.event.Query.ByType;
import khora.event.Query.RelatedTo;
import khora.event.Result;
import khora.event.Result.Thing;
import khora.event.Tuple;
import khora.event.Value;
import khora.event.Value.InstantValue;
import khora.event.Value.Ref;
import khora.event.Value.Text;
import khora.ontology.Checker;
import khora.ontology.Core;
import khora.ontology.Refusal;
import khora.ontology.StatementRef;
import org.junit.jupiter.api.Test;

class GraphTest {

    static final Actor ME = new Actor("test", Optional.empty());

    /** The id of the test ontology's assert, fixed so its class ids are constants. */
    static final EventId ONTOLOGY_ID = new EventId(UUID.fromString("00000000-0000-7000-8000-00000000000a"));

    static final String MEAL = ONTOLOGY_ID + "/0";
    static final String PRODUCT = ONTOLOGY_ID + "/1";

    private final Graph graph = seeded();

    /** A graph holding the core seed and the test ontology. */
    static Graph seeded() {
        Graph g = new Graph();
        g.apply(Core.seed(ME));
        g.apply(ontology());
        return g;
    }

    /** The test ontology: two classes, Meal and Product, each of type Class and member of the core scope. */
    static Event ontology() {
        return new Event(ONTOLOGY_ID, Optional.empty(), Optional.empty(), Optional.empty(), new Emitted(ME, new Assert(List.of(
                create("_:Meal"),
                create("_:Product"),
                tuple("_:Meal", "type", ref(Core.CLASS)),
                tuple("_:Meal", "label", new Text("Meal")),
                tuple("_:Product", "type", ref(Core.CLASS)),
                tuple("_:Product", "label", new Text("Product"))))));
    }

    /** The oatmeal assert: a meal at 08:00 containing 100 g of oats. */
    static Event oatmeal() {
        return assertOf(List.of(
                create("_:meal"),
                tuple("_:meal", "type", ref(MEAL)),
                tuple("_:meal", "eaten_at", new InstantValue(Instant.parse("2026-12-14T08:00:00Z"))),
                tuple("_:meal", "contains", new Ref(new Temp("_:oats"))),
                tuple("_:meal", "grams", new Value.Number(new BigDecimal(100))),
                create("_:oats"),
                tuple("_:oats", "type", ref(PRODUCT)),
                tuple("_:oats", "label", new Text("Oats"))));
    }

    static Ref ref(String id) {
        return new Ref(new Id(id));
    }

    static Tuple retract(String statementId) {
        return new Tuple(new Id(statementId), Optional.of("retracted"), Optional.of(new Text("true")));
    }

    static Tuple statement(String thingId, String attribute, Value value) {
        return new Tuple(new Id(thingId), Optional.of(attribute), Optional.of(value));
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

    private static ByType meals(String from, String to) {
        return new ByType(MEAL, Optional.empty(),
                Optional.of("eaten_at"), Optional.of(Instant.parse(from)), Optional.of(Instant.parse(to)));
    }

    static ByType all(String classId) {
        return new ByType(classId, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    private static ByType allMeals() {
        return all(MEAL);
    }

    private List<String> ids(ByType q) {
        return graph.query(q).things().stream().map(Thing::id).toList();
    }

    @Test
    void byTypeFindsTheMeal() {
        Event e = oatmeal();
        graph.apply(e);

        Result r = graph.query(allMeals());

        assertEquals(1, r.things().size());
        Thing meal = r.things().getFirst();
        assertEquals(e.id() + "/0", meal.id());
        assertEquals(List.of(ref(MEAL)), meal.attributes().get("type"));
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

        ByType fromOnly = new ByType(MEAL, Optional.empty(),
                Optional.of("eaten_at"), Optional.of(Instant.parse("2026-12-14T00:00:00Z")), Optional.empty());
        ByType toOnly = new ByType(MEAL, Optional.empty(),
                Optional.of("eaten_at"), Optional.empty(), Optional.of(Instant.parse("2026-12-14T00:00:00Z")));

        assertEquals(1, graph.query(fromOnly).things().size());
        assertEquals(0, graph.query(toOnly).things().size());
    }

    @Test
    void refsExpandOneLevelIncludingTheTypeTarget() {
        Event e = oatmeal();
        graph.apply(e);

        Thing meal = graph.query(allMeals()).things().getFirst();

        String oatsId = e.id() + "/5";
        assertEquals(Set.of(MEAL, oatsId), meal.expanded().keySet());
        assertEquals(new Thing(
                        oatsId,
                        Map.of("type", List.of(ref(PRODUCT)), "label", List.of(new Text("Oats"))),
                        Map.of()),
                meal.expanded().get(oatsId));
        assertEquals(List.of(new Text("Meal")), meal.expanded().get(MEAL).attributes().get("label"));
        assertEquals(Map.of(), meal.expanded().get(MEAL).expanded());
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
    void retractedTypeStopsCounting() {
        Event e = oatmeal();
        graph.apply(e);
        String meal = e.id() + "/0";

        graph.apply(assertOf(List.of(retract(e.id() + "/1"))));

        assertEquals(0, graph.query(allMeals()).things().size());
        assertEquals(Set.of(), graph.typesOf(meal));
    }

    @Test
    void retractedSubClassOfStopsCounting() {
        Event sub = assertOf(List.of(
                create("_:Breakfast"),
                tuple("_:Breakfast", "type", ref(Core.CLASS)),
                tuple("_:Breakfast", "subClassOf", ref(MEAL)),
                create("_:b"),
                tuple("_:b", "type", new Ref(new Temp("_:Breakfast")))));
        graph.apply(sub);
        String breakfast = sub.id() + "/0";
        assertEquals(List.of(sub.id() + "/3"), ids(allMeals()));

        graph.apply(assertOf(List.of(retract(sub.id() + "/2"))));

        assertEquals(List.of(), ids(allMeals()));
        assertEquals(Set.of(breakfast), graph.superClassesOf(breakfast));
        assertEquals(List.of(sub.id() + "/3"), ids(all(breakfast)));
    }

    @Test
    void queryByTypeIncludesSubclasses() {
        Event e = assertOf(List.of(
                create("_:Breakfast"),
                tuple("_:Breakfast", "type", ref(Core.CLASS)),
                tuple("_:Breakfast", "subClassOf", ref(MEAL)),
                create("_:EarlyBreakfast"),
                tuple("_:EarlyBreakfast", "type", ref(Core.CLASS)),
                tuple("_:EarlyBreakfast", "subClassOf", new Ref(new Temp("_:Breakfast"))),
                create("_:plain"),
                tuple("_:plain", "type", ref(MEAL)),
                create("_:early"),
                tuple("_:early", "type", new Ref(new Temp("_:EarlyBreakfast"))),
                create("_:oats"),
                tuple("_:oats", "type", ref(PRODUCT))));
        graph.apply(e);

        assertEquals(List.of(e.id() + "/6", e.id() + "/8"), ids(allMeals()));
        assertEquals(List.of(e.id() + "/8"), ids(all(e.id() + "/0")));
        assertEquals(List.of(e.id() + "/10"), ids(all(PRODUCT)));
    }

    @Test
    void queryByTypeFiltersByScope() {
        Event e = assertOf(List.of(
                create("_:Home"),
                tuple("_:Home", "type", ref(Core.SCOPE)),
                tuple("_:Home", "label", new Text("Home")),
                create("_:in"),
                tuple("_:in", "type", ref(MEAL)),
                tuple("_:in", "member_of", new Ref(new Temp("_:Home"))),
                create("_:out"),
                tuple("_:out", "type", ref(MEAL)),
                tuple("_:out", "member_of", ref(Core.CORE_SCOPE))));
        graph.apply(e);
        String home = e.id() + "/0";

        ByType inHome = new ByType(MEAL, Optional.of(home), Optional.empty(), Optional.empty(), Optional.empty());
        ByType inCore = new ByType(MEAL, Optional.of(Core.CORE_SCOPE), Optional.empty(), Optional.empty(), Optional.empty());

        assertEquals(List.of(e.id() + "/3"), ids(inHome));
        assertEquals(List.of(e.id() + "/6"), ids(inCore));
        assertEquals(List.of(e.id() + "/3", e.id() + "/6"), ids(allMeals()));

        graph.apply(assertOf(List.of(retract(e.id() + "/5"))));
        assertEquals(List.of(), ids(inHome));
    }

    @Test
    void thingWithTwoTypesIsFoundOnce() {
        Event e = assertOf(List.of(
                create("_:Breakfast"),
                tuple("_:Breakfast", "type", ref(Core.CLASS)),
                tuple("_:Breakfast", "subClassOf", ref(MEAL)),
                create("_:b"),
                tuple("_:b", "type", ref(MEAL)),
                tuple("_:b", "type", new Ref(new Temp("_:Breakfast")))));
        graph.apply(e);

        assertEquals(List.of(e.id() + "/3"), ids(allMeals()));
    }

    @Test
    void classNamedAndScopeNamedFindByLabel() {
        assertEquals(Optional.of(MEAL), graph.classNamed("Meal"));
        assertEquals(Optional.of(Core.PERSON), graph.classNamed("Person"));
        assertEquals(Optional.of(Core.TEXT), graph.classNamed("Text"));
        assertEquals(Optional.empty(), graph.classNamed("Nope"));
        assertEquals(Optional.empty(), graph.classNamed("Core"));
        assertEquals(Optional.of(Core.CORE_SCOPE), graph.scopeNamed("Core"));
        assertEquals(Optional.empty(), graph.scopeNamed("Meal"));
    }

    @Test
    void classNamedScopeFindsTheClass() {
        assertEquals(Optional.of(Core.SCOPE), graph.classNamed("Scope"));
        assertEquals(List.of(Core.SCOPE), graph.classesNamed("Scope"));
    }

    @Test
    void scopeTypeFindsCoreAndKhora() {
        assertEquals(List.of(Core.CORE_SCOPE, Core.KHORA), ids(all(Core.SCOPE)));
    }

    @Test
    void partOfToANonSystemIsRefused() {
        Event bad = assertOf(List.of(
                create("_:c"),
                tuple("_:c", "type", ref(Core.CONTAINER)),
                tuple("_:c", "part_of", ref(Core.EVENT))));
        Event good = assertOf(List.of(
                create("_:c"),
                tuple("_:c", "type", ref(Core.CONTAINER)),
                tuple("_:c", "part_of", ref(Core.KHORA))));
        Checker checker = new Checker(graph);

        List<Refusal> refusals = checker.check(((Assert) bad.body().action()).tuples());

        assertEquals(1, refusals.size(), refusals.toString());
        assertEquals(2, refusals.getFirst().tupleIndex());
        assertTrue(refusals.getFirst().reason().contains("part_of needs a ref to an instance of System"),
                refusals.getFirst().reason());
        assertEquals(List.of(), checker.check(((Assert) good.body().action()).tuples()));
    }

    @Test
    void classNamedRefusesAmbiguousLabel() {
        Event again = assertOf(List.of(
                create("_:Meal"), tuple("_:Meal", "type", ref(Core.CLASS)), tuple("_:Meal", "label", new Text("Meal"))));
        graph.apply(again);

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> graph.classNamed("Meal"));

        assertTrue(e.getMessage().contains(MEAL), e.getMessage());
        assertTrue(e.getMessage().contains(again.id() + "/0"), e.getMessage());
    }

    @Test
    void classesNamedListsEveryClassWithTheLabel() {
        Event again = assertOf(List.of(
                create("_:Meal"), tuple("_:Meal", "type", ref(Core.CLASS)), tuple("_:Meal", "label", new Text("Meal"))));
        graph.apply(again);

        assertEquals(List.of(MEAL, again.id() + "/0"), graph.classesNamed("Meal"));
        assertEquals(List.of(), graph.classesNamed("Nope"));
        assertEquals(List.of(), graph.classesNamed("Core"));
    }

    @Test
    void scopeNamedRefusesAmbiguousLabel() {
        Event e = assertOf(List.of(
                create("_:a"), tuple("_:a", "type", ref(Core.SCOPE)), tuple("_:a", "label", new Text("Home")),
                create("_:b"), tuple("_:b", "type", ref(Core.SCOPE)), tuple("_:b", "label", new Text("Home"))));
        graph.apply(e);

        IllegalArgumentException refusal = assertThrows(IllegalArgumentException.class, () -> graph.scopeNamed("Home"));

        assertTrue(refusal.getMessage().contains(e.id() + "/0"), refusal.getMessage());
        assertTrue(refusal.getMessage().contains(e.id() + "/3"), refusal.getMessage());
    }

    @Test
    void retractedLabelStopsNaming() {
        graph.apply(assertOf(List.of(retract(ONTOLOGY_ID + "/3"))));

        assertEquals(Optional.empty(), graph.classNamed("Meal"));
        assertEquals(Optional.empty(), graph.labelOf(MEAL));
    }

    @Test
    void viewAnswersFromTheGraph() {
        Event e = assertOf(List.of(
                create("_:portion"),
                tuple("_:portion", "type", ref(Core.PROPERTY)),
                tuple("_:portion", "label", new Text("portion")),
                tuple("_:portion", "domain", ref(MEAL)),
                tuple("_:portion", "range", ref(Core.NUMBER)),
                tuple("_:portion", "maxCount", new Value.Number(new BigDecimal(1)))));
        graph.apply(e);
        Event meal = oatmeal();
        graph.apply(meal);
        String portion = e.id() + "/0";
        String mealId = meal.id() + "/0";

        assertEquals(Set.of(MEAL), graph.typesOf(mealId));
        assertEquals(Set.of(), graph.typesOf("bogus/0"));
        assertEquals(Set.of(Core.DATATYPE, Core.CLASS), graph.superClassesOf(Core.DATATYPE));
        assertEquals(Set.of(Core.PERSON, Core.PRINCIPAL, Core.ENTITY), graph.superClassesOf(Core.PERSON));
        assertEquals(Set.of(MEAL), graph.superClassesOf(MEAL));
        assertEquals(List.of(portion), graph.propertiesNamed("portion"));
        assertEquals(List.of(Core.LABEL_PROPERTY), graph.propertiesNamed("label"));
        assertEquals(List.of(), graph.propertiesNamed("Meal"));
        assertEquals(Optional.of(MEAL), graph.domainOf(portion));
        assertEquals(Optional.empty(), graph.domainOf(Core.LABEL_PROPERTY));
        assertEquals(Optional.of(Core.NUMBER), graph.rangeOf(portion));
        assertEquals(Optional.of(Core.TEXT), graph.rangeOf(Core.LABEL_PROPERTY));
        assertEquals(Optional.of(1), graph.maxCountOf(portion));
        assertEquals(Optional.empty(), graph.maxCountOf(Core.LABEL_PROPERTY));
        assertEquals(1, graph.liveCount(mealId, "contains"));
        assertEquals(0, graph.liveCount(mealId, "portion"));
        assertEquals(0, graph.liveCount("bogus/0", "contains"));
        assertTrue(graph.isThing(mealId));
        assertFalse(graph.isThing(meal.id() + "/1"));
        assertEquals(Optional.of(new StatementRef(mealId, "contains")), graph.statementSubject(meal.id() + "/3"));
        assertEquals(Optional.empty(), graph.statementSubject("bogus/1"));
        assertEquals(Optional.of("Meal"), graph.labelOf(MEAL));
        assertEquals(Optional.empty(), graph.labelOf(mealId));

        graph.apply(assertOf(List.of(retract(meal.id() + "/3"))));
        assertEquals(0, graph.liveCount(mealId, "contains"));
        assertEquals(Optional.empty(), graph.statementSubject(meal.id() + "/3"));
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
                tuple("_:a", "type", ref(MEAL)),
                tuple("_:a", "contains", new Ref(new Temp("_:nowhere")))));

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> graph.apply(bad));
        assertTrue(e.getMessage().contains("_:nowhere"), e.getMessage());
        assertEquals(0, graph.query(allMeals()).things().size());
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
        Event e = assertOf(List.of(create("_:snack"), tuple("_:snack", "type", ref(MEAL))));
        graph.apply(e);

        assertEquals(0, graph.query(meals("2000-01-01T00:00:00Z", "2100-01-01T00:00:00Z")).things().size());
        ByType openRange = new ByType(MEAL, Optional.empty(), Optional.of("eaten_at"), Optional.empty(), Optional.empty());
        assertEquals(0, graph.query(openRange).things().size());
        assertEquals(List.of(e.id() + "/0"),
                graph.query(allMeals()).things().stream().map(Thing::id).toList());
    }

    @Test
    void knowsItsThingsAndStatements() {
        Graph g = seeded();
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

    private Event classes(String... names) {
        List<Tuple> t = new java.util.ArrayList<>();
        for (String n : names) {
            t.add(create("_:" + n));
            t.add(tuple("_:" + n, "type", ref(Core.CLASS)));
        }
        return assertOf(t);
    }

    private Event thing(String type) {
        return assertOf(List.of(create("_:t"), tuple("_:t", "type", ref(type))));
    }

    @Test
    void subclassOfSubclassIsFound() {
        Event cs = classes("A", "B");
        graph.apply(cs);
        String a = cs.id() + "/0";
        String b = cs.id() + "/2";
        graph.apply(assertOf(List.of(statement(a, "subClassOf", ref(MEAL)), statement(b, "subClassOf", ref(a)))));
        Event t = thing(b);
        graph.apply(t);

        assertEquals(List.of(t.id() + "/0"), ids(all(MEAL)));
        assertEquals(List.of(t.id() + "/0"), ids(all(a)));
    }

    @Test
    void retractedTypeLeavesTheIndex() {
        Event t = thing(MEAL);
        graph.apply(t);
        graph.apply(assertOf(List.of(retract(t.id() + "/1"))));

        assertEquals(List.of(), ids(allMeals()));
    }

    @Test
    void retractedSubClassOfCutsTheBranch() {
        Event cs = classes("A");
        graph.apply(cs);
        String a = cs.id() + "/0";
        Event sub = assertOf(List.of(statement(a, "subClassOf", ref(MEAL))));
        graph.apply(sub);
        Event t = thing(a);
        graph.apply(t);
        assertEquals(List.of(t.id() + "/0"), ids(allMeals()));

        graph.apply(assertOf(List.of(retract(sub.id() + "/0"))));

        assertEquals(List.of(), ids(allMeals()));
        assertEquals(List.of(t.id() + "/0"), ids(all(a)));
    }

    @Test
    void twoTypesUnderOneClassReturnOnce() {
        Event cs = classes("A");
        graph.apply(cs);
        String a = cs.id() + "/0";
        graph.apply(assertOf(List.of(statement(a, "subClassOf", ref(MEAL)))));
        Event t = assertOf(List.of(create("_:t"), tuple("_:t", "type", ref(a)), tuple("_:t", "type", ref(MEAL))));
        graph.apply(t);

        assertEquals(List.of(t.id() + "/0"), ids(allMeals()));
    }

    @Test
    void classAssertedAfterInstancesIsFound() {
        String later = "00000000-0000-7000-8000-0000000000ff/0";
        Event t = assertOf(List.of(create("_:t")));
        graph.apply(t);
        // A type value must name an existing thing, so the class is created first, then the index must key on its id.
        Event cs = classes("Late");
        graph.apply(cs);
        String late = cs.id() + "/0";
        Event i = thing(late);
        graph.apply(i);
        graph.apply(assertOf(List.of(statement(late, "subClassOf", ref(MEAL)))));

        assertEquals(List.of(i.id() + "/0"), ids(allMeals()));
        assertEquals(List.of(), ids(all(later)));
    }

    @Test
    void subClassOfCycleEnds() {
        Event cs = classes("A", "B");
        graph.apply(cs);
        String a = cs.id() + "/0";
        String b = cs.id() + "/2";
        graph.apply(assertOf(List.of(statement(a, "subClassOf", ref(b)), statement(b, "subClassOf", ref(a)))));
        Event ta = thing(a);
        Event tb = thing(b);
        graph.apply(ta);
        graph.apply(tb);

        assertEquals(List.of(ta.id() + "/0", tb.id() + "/0"), ids(all(a)));
        assertEquals(List.of(ta.id() + "/0", tb.id() + "/0"), ids(all(b)));
    }

    @Test
    void retractingANonRefTypeDoesNotThrow() {
        Event t = assertOf(List.of(create("_:t"), tuple("_:t", "type", new Text("x")), tuple("_:t", "subClassOf", new Text("y"))));
        graph.apply(t);
        graph.apply(assertOf(List.of(retract(t.id() + "/1"), retract(t.id() + "/2"))));
        graph.apply(assertOf(List.of(retract(t.id() + "/1"))));

        assertEquals(List.of(), ids(allMeals()));
    }

    @Test
    void queryDoesNotScanOtherClasses() {
        List<Tuple> tuples = new java.util.ArrayList<>();
        for (int i = 0; i < 1000; i++) {
            tuples.add(create("_:p" + i));
            tuples.add(tuple("_:p" + i, "type", ref(PRODUCT)));
        }
        graph.apply(assertOf(tuples));
        graph.apply(thing(MEAL));
        graph.resetVisited();

        assertEquals(1, ids(allMeals()).size());
        assertTrue(graph.visited() <= 1, "visited " + graph.visited());
    }
}
