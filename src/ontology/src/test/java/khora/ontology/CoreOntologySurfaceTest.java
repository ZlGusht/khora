package khora.ontology;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import khora.engine.Engine;
import khora.engine.EventLog;
import khora.engine.LoggedEvent;
import khora.event.Action;
import khora.event.Actor;
import khora.event.Emitted;
import khora.event.Event;
import khora.event.EventId;
import khora.event.Identity;
import khora.event.Tuple;
import khora.event.Value;
import org.junit.jupiter.api.Test;

class CoreOntologySurfaceTest {

    private static final Actor SELF = new Actor("khora:ontology", Optional.empty());

    private final ListLog log = new ListLog();
    private final Engine engine = new Engine(log, Clock.fixed(Instant.parse("2026-12-25T10:00:00Z"), ZoneOffset.UTC));

    @Test
    void seedsAnEmptyLogAtPositionOne() {
        new CoreOntologySurface(engine, SELF).ensureSeeded(log);

        assertEquals(1, log.lastPosition());
        Event seed = log.readFrom(1).getFirst().event();
        assertEquals(Core.SEED_ID, seed.id());
        assertEquals(new Emitted(SELF, new Action.Assert(Core.seedTuples())), seed.body());
    }

    @Test
    void doesNotSeedTwice() {
        new CoreOntologySurface(engine, SELF).ensureSeeded(log);
        new CoreOntologySurface(engine, SELF).ensureSeeded(log);

        assertEquals(1, log.lastPosition());
    }

    @Test
    void doesNotSeedTwiceFromTheSameSurface() {
        CoreOntologySurface surface = new CoreOntologySurface(engine, SELF);
        surface.ensureSeeded(log);
        surface.ensureSeeded(log);

        assertEquals(1, log.lastPosition());
    }

    @Test
    void refusesALogThatDoesNotStartWithTheSeed() {
        Tuple create = new Tuple(new Identity.Temp("_:n"), Optional.empty(), Optional.empty());
        log.append(new Event(
                EventId.next(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                new Emitted(SELF, new Action.Assert(List.of(create)))));

        IllegalStateException e = assertThrows(
                IllegalStateException.class, () -> new CoreOntologySurface(engine, SELF).ensureSeeded(log));

        assertTrue(e.getMessage().contains("Disposable log"), e.getMessage());
        assertEquals(1, log.lastPosition());
    }

    @Test
    void refusesAFirstEventWithTheSeedIdButOtherTuples() {
        List<Tuple> tuples = new ArrayList<>(Core.seedTuples());
        tuples.removeLast();
        log.append(new Event(
                Core.SEED_ID,
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                new Emitted(SELF, new Action.Assert(tuples))));

        IllegalStateException e = assertThrows(
                IllegalStateException.class, () -> new CoreOntologySurface(engine, SELF).ensureSeeded(log));

        assertTrue(e.getMessage().contains("Disposable log"), e.getMessage());
        assertEquals(1, log.lastPosition());
    }

    @Test
    void refusesAV1Seed() {
        log.append(new Event(
                Core.SEED_ID,
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                new Emitted(SELF, new Action.Assert(v1SeedTuples()))));

        IllegalStateException e = assertThrows(
                IllegalStateException.class, () -> new CoreOntologySurface(engine, SELF).ensureSeeded(log));

        assertTrue(e.getMessage().contains("Disposable log"), e.getMessage());
        assertEquals(1, log.lastPosition());
    }

    @Test
    void principalReplacesActor() {
        SeedView seed = new SeedView();

        assertEquals(Set.of(Core.PRINCIPAL), seed.refs(Core.PERSON, Core.SUB_CLASS_OF));
        assertEquals(Set.of(Core.PRINCIPAL), seed.refs(Core.AGENT, Core.SUB_CLASS_OF));
        assertEquals("Principal", seed.label(Core.PRINCIPAL));
        assertFalse(seed.labels().contains("Actor"));
    }

    @Test
    void kernelClassesFollowTheSketch() {
        SeedView seed = new SeedView();

        for (String c : List.of(Core.PRINCIPAL, Core.SURFACE, Core.EVENT)) {
            assertEquals(Set.of(Core.ENTITY), seed.refs(c, Core.SUB_CLASS_OF), seed.label(c));
        }
        for (String c : List.of(Core.ASSERTION, Core.QUERY, Core.ANSWER)) {
            assertEquals(Set.of(Core.EVENT), seed.refs(c, Core.SUB_CLASS_OF), seed.label(c));
        }
        for (String c : List.of(Core.INTERFACE, Core.DATASTORE, Core.SCOPE)) {
            assertEquals(Set.of(Core.SURFACE), seed.refs(c, Core.SUB_CLASS_OF), seed.label(c));
        }
        for (String c : List.of(Core.ENTITY, Core.ASSERTION, Core.QUERY, Core.ANSWER, Core.INTERFACE)) {
            assertEquals(Set.of(Core.CLASS), seed.refs(c, Core.TYPE), seed.label(c));
        }
        assertEquals(Set.of(), seed.refs(Core.ENTITY, Core.SUB_CLASS_OF));
        assertEquals(Set.of(), seed.refs(Core.CONTAINER, Core.SUB_CLASS_OF));
        assertEquals(Set.of(), seed.refs(Core.COMPONENT, Core.SUB_CLASS_OF));
    }

    @Test
    void systemIsAScope() {
        assertEquals(Set.of(Core.SCOPE), new SeedView().refs(Core.SYSTEM, Core.SUB_CLASS_OF));
    }

    @Test
    void partOfLinksContainerToSystem() {
        SeedView seed = new SeedView();

        assertEquals("part_of", Core.PART_OF);
        assertEquals(Core.PART_OF, seed.label(Core.PART_OF_PROPERTY));
        assertEquals(Set.of(Core.PROPERTY), seed.refs(Core.PART_OF_PROPERTY, Core.TYPE));
        assertEquals(Set.of(Core.CONTAINER), seed.refs(Core.PART_OF_PROPERTY, Core.DOMAIN));
        assertEquals(Set.of(Core.SYSTEM), seed.refs(Core.PART_OF_PROPERTY, Core.RANGE));
    }

    @Test
    void khoraCoreSystemIsData() {
        SeedView seed = new SeedView();
        Map<String, String> containers = new LinkedHashMap<>();
        containers.put(Core.KHORA_ENGINE, "Khora engine");
        containers.put(Core.EVENT_LOG, "Event log");
        containers.put(Core.GRAPH_DATASTORE, "Graph datastore");
        containers.put(Core.CLI, "CLI");
        containers.put(Core.SDK, "SDK");
        containers.put(Core.CORE_ONTOLOGY, "Core ontology");
        containers.put(Core.SCOPE_CONTAINER, "Scope");
        containers.put(Core.EXTERNAL_SOURCES, "External sources");
        Map<String, Set<String>> extra = Map.of(
                Core.EVENT_LOG, Set.of(Core.DATASTORE),
                Core.GRAPH_DATASTORE, Set.of(Core.DATASTORE),
                Core.CLI, Set.of(Core.INTERFACE),
                Core.SDK, Set.of(Core.INTERFACE));

        assertEquals("Khora", seed.label(Core.KHORA));
        assertEquals(Set.of(Core.SYSTEM), seed.refs(Core.KHORA, Core.TYPE));
        assertEquals(Set.of(Core.CORE_SCOPE), seed.refs(Core.KHORA, Core.MEMBER_OF));
        for (Map.Entry<String, String> c : containers.entrySet()) {
            Set<String> types = new HashSet<>(Set.of(Core.CONTAINER));
            types.addAll(extra.getOrDefault(c.getKey(), Set.of()));
            assertEquals(c.getValue(), seed.label(c.getKey()));
            assertEquals(types, seed.refs(c.getKey(), Core.TYPE), c.getValue());
            assertEquals(Set.of(Core.KHORA), seed.refs(c.getKey(), Core.PART_OF), c.getValue());
            assertEquals(Set.of(Core.CORE_SCOPE), seed.refs(c.getKey(), Core.MEMBER_OF), c.getValue());
        }
    }

    @Test
    void everyCoreThingIsMemberOfCore() {
        SeedView seed = new SeedView();

        for (String id : seed.ids()) {
            assertEquals(Set.of(Core.CORE_SCOPE), seed.refs(id, Core.MEMBER_OF), seed.label(id));
        }
    }

    @Test
    void coreIdsAreStable() throws IllegalAccessException {
        assertEquals("00000000-0000-7000-8000-000000000000", Core.SEED_ID.toString());
        Map<String, String> labels = new LinkedHashMap<>();
        labels.put("CLASS", "Class");
        labels.put("PROPERTY", "Property");
        labels.put("DATATYPE", "Datatype");
        labels.put("TEXT", "Text");
        labels.put("NUMBER", "Number");
        labels.put("INSTANT", "Instant");
        labels.put("ENTITY", "Entity");
        labels.put("SURFACE", "Surface");
        labels.put("SCOPE", "Scope");
        labels.put("SYSTEM", "System");
        labels.put("DATASTORE", "Datastore");
        labels.put("INTERFACE", "Interface");
        labels.put("CONTAINER", "Container");
        labels.put("COMPONENT", "Component");
        labels.put("EVENT", "Event");
        labels.put("ASSERTION", "Assertion");
        labels.put("QUERY", "Query");
        labels.put("ANSWER", "Answer");
        labels.put("PRINCIPAL", "Principal");
        labels.put("PERSON", "Person");
        labels.put("AGENT", "Agent");
        labels.put("TYPE_PROPERTY", "type");
        labels.put("SUB_CLASS_OF_PROPERTY", "subClassOf");
        labels.put("DOMAIN_PROPERTY", "domain");
        labels.put("RANGE_PROPERTY", "range");
        labels.put("MAX_COUNT_PROPERTY", "maxCount");
        labels.put("LABEL_PROPERTY", "label");
        labels.put("MEMBER_OF_PROPERTY", "member_of");
        labels.put("PART_OF_PROPERTY", "part_of");
        labels.put("CORE_SCOPE", "Core");
        labels.put("KHORA", "Khora");
        labels.put("KHORA_ENGINE", "Khora engine");
        labels.put("EVENT_LOG", "Event log");
        labels.put("GRAPH_DATASTORE", "Graph datastore");
        labels.put("CLI", "CLI");
        labels.put("SDK", "SDK");
        labels.put("CORE_ONTOLOGY", "Core ontology");
        labels.put("SCOPE_CONTAINER", "Scope");
        labels.put("EXTERNAL_SOURCES", "External sources");
        List<Tuple> tuples = Core.seedTuples();
        SeedView seed = new SeedView();

        Map<String, String> ids = new LinkedHashMap<>();
        for (Field f : Core.class.getFields()) {
            if (Modifier.isStatic(f.getModifiers())
                    && f.get(null) instanceof String value
                    && value.startsWith(Core.SEED_ID + "/")) {
                ids.put(f.getName(), value);
            }
        }

        assertEquals(labels.keySet(), ids.keySet());
        int n = 0;
        for (Map.Entry<String, String> e : labels.entrySet()) {
            assertEquals(Core.SEED_ID + "/" + n, ids.get(e.getKey()), e.getKey());
            assertTrue(tuples.get(n).attribute().isEmpty(), e.getKey() + " is not created by tuple " + n);
            assertEquals(e.getValue(), seed.label(ids.get(e.getKey())), e.getKey());
            n++;
        }
        assertEquals(n, seed.ids().size());
        assertEquals(tuples, Core.seedTuples());
    }

    @Test
    void seedHoldsNoDomainWord() {
        assertEquals(
                Set.of(
                        "Class", "Property", "Datatype", "Text", "Number", "Instant", "Entity", "Surface", "Scope",
                        "System", "Datastore", "Interface", "Container", "Component", "Event", "Assertion", "Query",
                        "Answer", "Principal", "Person", "Agent",
                        "type", "subClassOf", "domain", "range", "maxCount", "label", "member_of", "part_of",
                        "Core", "Khora", "Khora engine", "Event log", "Graph datastore", "CLI", "SDK",
                        "Core ontology", "External sources"),
                new SeedView().labels());
    }

    /** The seed as stored: each thing's id ({@code <seed>/<n>}) to its values, refs resolved to ids. */
    private static final class SeedView {
        private final Map<String, Map<String, List<Value>>> things = new LinkedHashMap<>();

        SeedView() {
            List<Tuple> tuples = Core.seedTuples();
            Map<Identity, String> temps = new HashMap<>();
            for (int i = 0; i < tuples.size(); i++) {
                if (tuples.get(i).attribute().isEmpty()) {
                    String id = Core.SEED_ID + "/" + i;
                    assertEquals(null, temps.put(tuples.get(i).identity(), id), "temp created twice");
                    things.put(id, new LinkedHashMap<>());
                }
            }
            for (Tuple t : tuples) {
                if (t.attribute().isEmpty()) {
                    continue;
                }
                Value v = t.value().orElseThrow();
                if (v instanceof Value.Ref(Identity target)) {
                    v = new Value.Ref(new Identity.Id(temps.get(target)));
                }
                things.get(temps.get(t.identity()))
                        .computeIfAbsent(t.attribute().get(), a -> new ArrayList<>())
                        .add(v);
            }
        }

        Set<String> ids() {
            return things.keySet();
        }

        Set<String> refs(String id, String attribute) {
            Set<String> out = new HashSet<>();
            for (Value v : things.get(id).getOrDefault(attribute, List.of())) {
                out.add(((Identity.Id) ((Value.Ref) v).target()).value());
            }
            return out;
        }

        String label(String id) {
            List<Value> ls = things.get(id).getOrDefault(Core.LABEL, List.of());
            assertEquals(1, ls.size(), id + " labels " + ls);
            return ((Value.Text) ls.getFirst()).v();
        }

        Set<String> labels() {
            Set<String> out = new HashSet<>();
            for (String id : things.keySet()) {
                out.add(label(id));
            }
            return out;
        }
    }

    /** The v1 seed's tuples, as {@code Core} wrote them before v2: the 24 things, then their statements. */
    private static List<Tuple> v1SeedTuples() {
        String[][] things = {
            {"Class", "Class"}, {"Property", "Class"}, {"Datatype", "Class", "subClassOf", "Class"},
            {"Text", "Datatype"}, {"Number", "Datatype"}, {"Instant", "Datatype"},
            {"Scope", "Class", "subClassOf", "Surface"}, {"System", "Class"}, {"Container", "Class"},
            {"Component", "Class"}, {"Surface", "Class"}, {"Datastore", "Class", "subClassOf", "Surface"},
            {"Event", "Class"}, {"Actor", "Class"}, {"Person", "Class", "subClassOf", "Actor"},
            {"Agent", "Class", "subClassOf", "Actor"},
            {"type", "Property", "range", "Class"},
            {"subClassOf", "Property", "domain", "Class", "range", "Class"},
            {"domain", "Property", "domain", "Property", "range", "Class"},
            {"range", "Property", "domain", "Property", "range", "Class"},
            {"maxCount", "Property", "domain", "Property", "range", "Number"},
            {"label", "Property", "range", "Text"},
            {"member_of", "Property", "range", "Scope"},
            {"Core", "Scope"}};
        List<Tuple> tuples = new ArrayList<>();
        for (String[] t : things) {
            tuples.add(new Tuple(v1Temp(t[0]), Optional.empty(), Optional.empty()));
        }
        for (String[] t : things) {
            tuples.add(v1Statement(t[0], Core.TYPE, v1Ref(t[1])));
            tuples.add(v1Statement(t[0], Core.LABEL, new Value.Text(t[0])));
            tuples.add(v1Statement(t[0], Core.MEMBER_OF, v1Ref("Core")));
            for (int i = 2; i < t.length; i += 2) {
                tuples.add(v1Statement(t[0], t[i], v1Ref(t[i + 1])));
            }
        }
        return tuples;
    }

    private static Identity.Temp v1Temp(String label) {
        return new Identity.Temp("_:" + label);
    }

    private static Value v1Ref(String label) {
        return new Value.Ref(v1Temp(label));
    }

    private static Tuple v1Statement(String label, String attribute, Value v) {
        return new Tuple(v1Temp(label), Optional.of(attribute), Optional.of(v));
    }

    /** An in-memory log: positions start at 1. A copy of the engine tests' helper. */
    private static final class ListLog implements EventLog {
        private final List<Event> events = new ArrayList<>();

        @Override
        public long append(Event e) {
            events.add(e);
            return events.size();
        }

        @Override
        public List<LoggedEvent> readFrom(long position) {
            List<LoggedEvent> out = new ArrayList<>();
            for (long p = Math.max(position, 1); p <= events.size(); p++) {
                out.add(new LoggedEvent(p, events.get((int) (p - 1))));
            }
            return out;
        }

        @Override
        public long lastPosition() {
            return events.size();
        }
    }
}
