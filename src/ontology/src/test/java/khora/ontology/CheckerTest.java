package khora.ontology;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import khora.event.Identity;
import khora.event.Identity.Id;
import khora.event.Identity.Temp;
import khora.event.Tuple;
import khora.event.Value;
import org.junit.jupiter.api.Test;

class CheckerTest {

    private static final String ONTOLOGY_EVENT = "11111111-0000-7000-8000-000000000001";
    private static final String DATA_EVENT = "11111111-0000-7000-8000-000000000002";

    /** A test ontology, checked against the core words like any other. */
    private static final List<Tuple> ONTOLOGY = ontology();

    private final ListView view = new ListView();

    {
        view.store(Core.SEED_ID.toString(), Core.seedTuples());
    }

    private final Map<String, String> classes = view.store(ONTOLOGY_EVENT, ONTOLOGY);
    private final String meal = classes.get("_:Meal");
    private final String object = classes.get("_:Object");
    private final String product = classes.get("_:Product");
    private final String scope = classes.get("_:Test");
    private final Map<String, String> data = view.store(DATA_EVENT, List.of(
            create("_:oats"),
            create("_:breakfast"),
            set("_:oats", Core.TYPE, ref(product)),
            set("_:breakfast", Core.TYPE, ref(meal)),
            set("_:breakfast", "eaten_at", instant("2026-12-25T08:00:00Z"))));
    private final String oats = data.get("_:oats");
    private final String breakfast = data.get("_:breakfast");
    private final Checker checker = new Checker(view);

    @Test
    void acceptsAWellTypedThing() {
        assertEquals(List.of(), checker.check(List.of(
                create("_:m"),
                set("_:m", Core.TYPE, ref(meal)),
                set("_:m", "grams", number(100)),
                set("_:m", "eaten_at", instant("2026-12-25T12:00:00Z")),
                set("_:m", Core.LABEL, new Value.Text("lunch")))));
    }

    @Test
    void testOntologyIsAcceptedByTheCoreWords() {
        ListView coreOnly = new ListView();
        coreOnly.store(Core.SEED_ID.toString(), Core.seedTuples());

        assertEquals(List.of(), new Checker(coreOnly).check(ONTOLOGY));
    }

    @Test
    void refusesACreatedThingWithoutType() {
        List<Refusal> refusals = checker.check(List.of(
                create("_:m"),
                set("_:m", Core.LABEL, new Value.Text("lunch"))));

        assertRefused(refusals, 0, "no type");
    }

    @Test
    void refusesTypeThatIsNotAClass() {
        List<Refusal> refusals = checker.check(List.of(
                create("_:m"),
                set("_:m", Core.TYPE, ref(oats))));

        assertRefused(refusals, 1, "Class");
    }

    @Test
    void refusesUnknownProperty() {
        List<Refusal> refusals = checker.check(List.of(
                create("_:m"),
                set("_:m", Core.TYPE, ref(meal)),
                set("_:m", "widht", number(3))));

        assertRefused(refusals, 2, "unknown property widht for Meal");
    }

    @Test
    void unknownPropertyNamesTheLabelOfATypeFromTheSameAssert() {
        List<Refusal> refusals = checker.check(List.of(
                create("_:Dish"),
                create("_:d"),
                set("_:Dish", Core.TYPE, ref(Core.CLASS)),
                set("_:Dish", Core.LABEL, new Value.Text("Dish")),
                set("_:Dish", Core.MEMBER_OF, ref(scope)),
                set("_:d", Core.TYPE, temp("_:Dish")),
                set("_:d", "widht", number(3))));

        assertRefused(refusals, 6, "unknown property widht for Dish");
    }

    @Test
    void unknownPropertyNamesTheTypeIdWhenItHasNoLabel() {
        List<Refusal> refusals = checker.check(List.of(
                create("_:m"),
                set("_:m", Core.TYPE, ref(object)),
                set("_:m", "widht", number(3))));

        assertRefused(refusals, 2, "unknown property widht for " + object);
    }

    @Test
    void refusesPropertyOutsideItsDomain() {
        List<Refusal> refusals = checker.check(List.of(
                create("_:m"),
                set("_:m", Core.TYPE, ref(meal)),
                set("_:m", "name", new Value.Text("lunch"))));

        assertRefused(refusals, 2, "unknown property name");
    }

    @Test
    void refusesWrongLiteral() {
        List<Refusal> refusals = checker.check(List.of(
                create("_:m"),
                set("_:m", Core.TYPE, ref(meal)),
                set("_:m", "grams", new Value.Text("сто"))));

        assertRefused(refusals, 2, "Number");
    }

    @Test
    void refusesRefToWrongClass() {
        List<Refusal> refusals = checker.check(List.of(
                create("_:m"),
                set("_:m", Core.TYPE, ref(meal)),
                set("_:m", "contains", ref(breakfast))));

        assertRefused(refusals, 2, object);
    }

    @Test
    void acceptsRefToSubclassOfRange() {
        assertEquals(List.of(), checker.check(List.of(
                create("_:m"),
                set("_:m", Core.TYPE, ref(meal)),
                set("_:m", "contains", ref(oats)))));
    }

    @Test
    void refusesSecondValueOverMaxCountInSameAssert() {
        List<Refusal> refusals = checker.check(List.of(
                create("_:m"),
                set("_:m", Core.TYPE, ref(meal)),
                set("_:m", "eaten_at", instant("2026-12-25T12:00:00Z")),
                set("_:m", "eaten_at", instant("2026-12-25T13:00:00Z"))));

        assertRefused(refusals, 3, "maxCount 1");
    }

    @Test
    void refusesSecondValueOverMaxCountAcrossAsserts() {
        assertEquals(1, view.liveCount(breakfast, "eaten_at"));

        List<Refusal> refusals = checker.check(List.of(
                new Tuple(new Id(breakfast), Optional.of("eaten_at"), Optional.of(instant("2026-12-25T09:00:00Z")))));

        assertRefused(refusals, 0, "maxCount 1");
    }

    @Test
    void retractionInSameAssertFreesMaxCount() {
        String old = view.statementOf(breakfast, "eaten_at");

        assertEquals(List.of(), checker.check(List.of(
                new Tuple(new Id(breakfast), Optional.of("eaten_at"), Optional.of(instant("2026-12-25T09:00:00Z"))),
                new Tuple(new Id(old), Optional.of(Checker.RETRACTED), Optional.of(new Value.Text("true"))))));
    }

    @Test
    void ontologyTuplesAreCheckedAgainstCoreWords() {
        List<Refusal> refusals = checker.check(List.of(
                create("_:Dish"),
                set("_:Dish", Core.TYPE, ref(Core.CLASS)),
                set("_:Dish", Core.SUB_CLASS_OF, new Value.Text("Meal")),
                set("_:Dish", Core.MEMBER_OF, ref(scope))));

        assertRefused(refusals, 2, "subClassOf");
    }

    @Test
    void newClassAndItsInstanceInOneAssertAreAccepted() {
        assertEquals(List.of(), checker.check(List.of(
                create("_:Dish"),
                create("_:d"),
                set("_:Dish", Core.TYPE, ref(Core.CLASS)),
                set("_:Dish", Core.SUB_CLASS_OF, ref(meal)),
                set("_:Dish", Core.LABEL, new Value.Text("Dish")),
                set("_:Dish", Core.MEMBER_OF, ref(scope)),
                set("_:d", Core.TYPE, temp("_:Dish")),
                set("_:d", "grams", number(5)),
                set("_:d", "contains", ref(oats)))));
    }

    @Test
    void rangeRefusalNamesTheRangeLabel() {
        List<Refusal> refusals = checker.check(List.of(
                create("_:m"),
                set("_:m", Core.TYPE, ref(meal)),
                set("_:m", "follows", ref(oats))));

        assertRefused(refusals, 2, "follows needs a ref to an instance of Meal");
    }

    @Test
    void doubledRetractionDoesNotFreeTwoSlots() {
        String old = view.statementOf(breakfast, "eaten_at");
        Tuple retract = new Tuple(new Id(old), Optional.of(Checker.RETRACTED), Optional.of(new Value.Text("true")));

        List<Refusal> refusals = checker.check(List.of(
                retract,
                retract,
                new Tuple(new Id(breakfast), Optional.of("eaten_at"), Optional.of(instant("2026-12-25T09:00:00Z"))),
                new Tuple(new Id(breakfast), Optional.of("eaten_at"), Optional.of(instant("2026-12-25T10:00:00Z")))));

        assertRefused(refusals, 3, "maxCount 1");
    }

    @Test
    void refusesAStatementAboutACoreThing() {
        List<Refusal> refusals = checker.check(List.of(
                new Tuple(new Id(Core.CLASS), Optional.of(Core.LABEL), Optional.of(new Value.Text("Klass")))));

        assertRefused(refusals, 0, "the core ontology is fixed");
    }

    @Test
    void refusesRetractingACoreStatement() {
        String coreStatement = view.statementOf(Core.CLASS, Core.LABEL);
        assertTrue(coreStatement.startsWith(Core.SEED_ID + "/"), coreStatement);

        List<Refusal> refusals = checker.check(List.of(
                new Tuple(new Id(coreStatement), Optional.of(Checker.RETRACTED), Optional.of(new Value.Text("true")))));

        assertRefused(refusals, 0, "the core ontology is fixed");
    }

    @Test
    void refusesANewClassWithoutMemberOf() {
        List<Refusal> refusals = checker.check(List.of(
                create("_:Dish"),
                set("_:Dish", Core.TYPE, ref(Core.CLASS)),
                set("_:Dish", Core.LABEL, new Value.Text("Dish"))));

        assertRefused(refusals, 0, "member_of");
    }

    @Test
    void refusesANewPropertyWithTwoMemberOf() {
        List<Refusal> refusals = checker.check(List.of(
                create("_:size"),
                set("_:size", Core.TYPE, ref(Core.PROPERTY)),
                set("_:size", Core.LABEL, new Value.Text("size")),
                set("_:size", Core.MEMBER_OF, ref(scope)),
                set("_:size", Core.MEMBER_OF, ref(Core.CORE_SCOPE))));

        assertRefused(refusals, 4, "member_of");
    }

    @Test
    void refusesANewDatatypeWithoutMemberOf() {
        List<Refusal> refusals = checker.check(List.of(
                create("_:Colour"),
                set("_:Colour", Core.TYPE, ref(Core.DATATYPE))));

        assertRefused(refusals, 0, "member_of");
    }

    @Test
    void retypingAStoredThingAsAClassNeedsMemberOf() {
        List<Refusal> refusals = checker.check(List.of(
                setStored(breakfast, Core.TYPE, ref(Core.CLASS))));

        assertRefused(refusals, 0, "class or property " + breakfast + " needs one member_of");
    }

    @Test
    void retypingAStoredThingThatHasMemberOfIsAccepted() {
        Map<String, String> stored = view.store("ev-stored", List.of(
                create("_:old"),
                set("_:old", Core.TYPE, ref(meal)),
                set("_:old", Core.MEMBER_OF, ref(scope))));

        assertEquals(List.of(), checker.check(List.of(
                setStored(stored.get("_:old"), Core.TYPE, ref(Core.CLASS)))));
    }

    @Test
    void retypingAStoredThingWhoseOnlyMemberOfIsRetractedInTheAssertNeedsMemberOf() {
        Map<String, String> stored = view.store("ev-stored-a", List.of(
                create("_:old"),
                set("_:old", Core.TYPE, ref(meal)),
                set("_:old", Core.MEMBER_OF, ref(scope))));
        String old = stored.get("_:old");
        String membership = view.statementOf(old, Core.MEMBER_OF);

        List<Refusal> refusals = checker.check(List.of(
                setStored(old, Core.TYPE, ref(Core.CLASS)),
                new Tuple(new Id(membership), Optional.of(Checker.RETRACTED), Optional.of(new Value.Text("true")))));

        assertRefused(refusals, 0, "needs one member_of");
    }

    @Test
    void retypingAStoredThingAndAddingMemberOfInTheSameAssertIsAccepted() {
        assertEquals(List.of(), checker.check(List.of(
                setStored(breakfast, Core.TYPE, ref(Core.CLASS)),
                setStored(breakfast, Core.MEMBER_OF, ref(scope)))));
    }

    @Test
    void retypingAStoredThingThatAddsASecondMemberOfIsRefused() {
        Map<String, String> stored = view.store("ev-stored-c", List.of(
                create("_:old"),
                set("_:old", Core.TYPE, ref(meal)),
                set("_:old", Core.MEMBER_OF, ref(scope))));

        List<Refusal> refusals = checker.check(List.of(
                setStored(stored.get("_:old"), Core.TYPE, ref(Core.CLASS)),
                setStored(stored.get("_:old"), Core.MEMBER_OF, ref(Core.CORE_SCOPE))));

        assertRefused(refusals, 0, "more than one member_of");
    }

    @Test
    void retypingAStoredThingAsADatatypeNeedsMemberOf() {
        List<Refusal> refusals = checker.check(List.of(
                setStored(breakfast, Core.TYPE, ref(Core.DATATYPE))));

        assertRefused(refusals, 0, "needs one member_of");
    }

    @Test
    void anInstanceNeedsNoMemberOf() {
        assertEquals(List.of(), checker.check(List.of(
                create("_:m"),
                set("_:m", Core.TYPE, ref(meal)))));
    }

    private static List<Tuple> ontology() {
        List<Tuple> t = new ArrayList<>();
        List<String> names = List.of(
                "_:Occurrence", "_:Meal", "_:Object", "_:Product", "_:grams", "_:eaten_at", "_:contains", "_:name",
                "_:follows");
        t.add(create("_:Test"));
        for (String name : names) {
            t.add(create(name));
        }
        t.add(set("_:Test", Core.TYPE, ref(Core.SCOPE)));
        t.add(set("_:Test", Core.LABEL, new Value.Text("Test")));
        for (String name : names) {
            t.add(set(name, Core.MEMBER_OF, temp("_:Test")));
        }
        t.add(set("_:Occurrence", Core.TYPE, ref(Core.CLASS)));
        t.add(set("_:Meal", Core.TYPE, ref(Core.CLASS)));
        t.add(set("_:Meal", Core.LABEL, new Value.Text("Meal")));
        t.add(set("_:Meal", Core.SUB_CLASS_OF, temp("_:Occurrence")));
        t.add(set("_:Object", Core.TYPE, ref(Core.CLASS)));
        t.add(set("_:Product", Core.TYPE, ref(Core.CLASS)));
        t.add(set("_:Product", Core.SUB_CLASS_OF, temp("_:Object")));
        t.addAll(property("_:grams", "grams", "_:Meal", ref(Core.NUMBER)));
        t.addAll(property("_:eaten_at", "eaten_at", "_:Meal", ref(Core.INSTANT)));
        t.add(set("_:eaten_at", Core.MAX_COUNT, number(1)));
        t.addAll(property("_:contains", "contains", "_:Meal", temp("_:Object")));
        t.addAll(property("_:name", "name", "_:Product", ref(Core.TEXT)));
        t.addAll(property("_:follows", "follows", "_:Meal", temp("_:Meal")));
        return List.copyOf(t);
    }

    private static void assertRefused(List<Refusal> refusals, int index, String reasonPart) {
        assertEquals(1, refusals.size(), refusals.toString());
        assertEquals(index, refusals.getFirst().tupleIndex(), refusals.toString());
        assertTrue(refusals.getFirst().reason().contains(reasonPart), refusals.getFirst().reason());
    }

    private static Tuple create(String temp) {
        return new Tuple(new Temp(temp), Optional.empty(), Optional.empty());
    }

    private static Tuple set(String temp, String attribute, Value v) {
        return new Tuple(new Temp(temp), Optional.of(attribute), Optional.of(v));
    }

    private static Tuple setStored(String id, String attribute, Value v) {
        return new Tuple(new Id(id), Optional.of(attribute), Optional.of(v));
    }

    /** The type, label, domain and range tuples of a Property. */
    private static List<Tuple> property(String temp, String label, String domainTemp, Value range) {
        return List.of(
                set(temp, Core.TYPE, ref(Core.PROPERTY)),
                set(temp, Core.LABEL, new Value.Text(label)),
                set(temp, Core.DOMAIN, temp(domainTemp)),
                set(temp, Core.RANGE, range));
    }

    private static Value ref(String id) {
        return new Value.Ref(new Id(id));
    }

    private static Value temp(String name) {
        return new Value.Ref(new Temp(name));
    }

    private static Value number(int n) {
        return new Value.Number(BigDecimal.valueOf(n));
    }

    private static Value instant(String s) {
        return new Value.InstantValue(Instant.parse(s));
    }

    /** An {@link OntologyView} over tuple lists stored as if each were one Assert event. */
    private static final class ListView implements OntologyView {

        private record Statement(String subject, String attribute, Value value) {}

        private final Set<String> things = new HashSet<>();
        private final Map<String, Statement> statements = new LinkedHashMap<>();
        private final Set<String> retracted = new HashSet<>();

        /** Stores the tuples under {@code eventId}; returns each temp's stored id. */
        Map<String, String> store(String eventId, List<Tuple> tuples) {
            Map<String, String> temps = new HashMap<>();
            for (int i = 0; i < tuples.size(); i++) {
                if (tuples.get(i).attribute().isEmpty()) {
                    String id = eventId + "/" + i;
                    temps.put(((Temp) tuples.get(i).identity()).name(), id);
                    things.add(id);
                }
            }
            for (int i = 0; i < tuples.size(); i++) {
                Tuple t = tuples.get(i);
                if (t.attribute().isEmpty()) {
                    continue;
                }
                String subject = resolve(temps, t.identity());
                if (t.attribute().get().equals(Checker.RETRACTED)) {
                    retracted.add(subject);
                    continue;
                }
                Value v = t.value().orElseThrow();
                if (v instanceof Value.Ref(Identity target)) {
                    v = new Value.Ref(new Id(resolve(temps, target)));
                }
                statements.put(eventId + "/" + i, new Statement(subject, t.attribute().get(), v));
            }
            return temps;
        }

        String statementOf(String thingId, String attribute) {
            return live().entrySet().stream()
                    .filter(e -> e.getValue().subject().equals(thingId) && e.getValue().attribute().equals(attribute))
                    .map(Map.Entry::getKey)
                    .findFirst()
                    .orElseThrow();
        }

        @Override
        public Set<String> typesOf(String thingId) {
            return new LinkedHashSet<>(refs(thingId, Core.TYPE));
        }

        @Override
        public Set<String> superClassesOf(String classId) {
            Set<String> out = new LinkedHashSet<>();
            List<String> todo = new ArrayList<>(List.of(classId));
            while (!todo.isEmpty()) {
                String c = todo.removeLast();
                if (out.add(c)) {
                    todo.addAll(refs(c, Core.SUB_CLASS_OF));
                }
            }
            return out;
        }

        @Override
        public List<String> propertiesNamed(String label) {
            return things.stream()
                    .filter(id -> typesOf(id).contains(Core.PROPERTY))
                    .filter(id -> values(id, Core.LABEL).contains(new Value.Text(label)))
                    .sorted()
                    .toList();
        }

        @Override
        public Optional<String> domainOf(String propertyId) {
            return refs(propertyId, Core.DOMAIN).stream().findFirst();
        }

        @Override
        public Optional<String> rangeOf(String propertyId) {
            return refs(propertyId, Core.RANGE).stream().findFirst();
        }

        @Override
        public Optional<Integer> maxCountOf(String propertyId) {
            return values(propertyId, Core.MAX_COUNT).stream()
                    .map(v -> ((Value.Number) v).v().intValueExact())
                    .findFirst();
        }

        @Override
        public int liveCount(String thingId, String attribute) {
            return values(thingId, attribute).size();
        }

        @Override
        public boolean isThing(String id) {
            return things.contains(id);
        }

        @Override
        public Optional<String> labelOf(String id) {
            return values(id, Core.LABEL).stream()
                    .map(v -> ((Value.Text) v).v())
                    .findFirst();
        }

        @Override
        public List<String> classesNamed(String label) {
            return things.stream()
                    .filter(id -> typesOf(id).stream().anyMatch(t -> superClassesOf(t).contains(Core.CLASS)))
                    .filter(id -> values(id, Core.LABEL).contains(new Value.Text(label)))
                    .sorted()
                    .toList();
        }

        @Override
        public Optional<StatementRef> statementSubject(String statementId) {
            return Optional.ofNullable(live().get(statementId)).map(s -> new StatementRef(s.subject(), s.attribute()));
        }

        private Map<String, Statement> live() {
            Map<String, Statement> out = new LinkedHashMap<>(statements);
            out.keySet().removeAll(retracted);
            return out;
        }

        private List<Value> values(String thingId, String attribute) {
            return live().values().stream()
                    .filter(s -> s.subject().equals(thingId) && s.attribute().equals(attribute))
                    .map(Statement::value)
                    .toList();
        }

        private List<String> refs(String thingId, String attribute) {
            return values(thingId, attribute).stream()
                    .map(v -> ((Id) ((Value.Ref) v).target()).value())
                    .toList();
        }

        private static String resolve(Map<String, String> temps, Identity identity) {
            return switch (identity) {
                case Temp t -> temps.get(t.name());
                case Id id -> id.value();
            };
        }
    }
}
