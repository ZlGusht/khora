package khora.ontology;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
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
    void coreIdsAreStable() throws IllegalAccessException {
        assertEquals("00000000-0000-7000-8000-000000000000", Core.SEED_ID.toString());
        Map<String, String> labels = new LinkedHashMap<>();
        labels.put("CLASS", "Class");
        labels.put("PROPERTY", "Property");
        labels.put("DATATYPE", "Datatype");
        labels.put("TEXT", "Text");
        labels.put("NUMBER", "Number");
        labels.put("INSTANT", "Instant");
        labels.put("SCOPE", "Scope");
        labels.put("SYSTEM", "System");
        labels.put("CONTAINER", "Container");
        labels.put("COMPONENT", "Component");
        labels.put("SURFACE", "Surface");
        labels.put("DATASTORE", "Datastore");
        labels.put("EVENT", "Event");
        labels.put("ACTOR", "Actor");
        labels.put("PERSON", "Person");
        labels.put("AGENT", "Agent");
        labels.put("TYPE_PROPERTY", "type");
        labels.put("SUB_CLASS_OF_PROPERTY", "subClassOf");
        labels.put("DOMAIN_PROPERTY", "domain");
        labels.put("RANGE_PROPERTY", "range");
        labels.put("MAX_COUNT_PROPERTY", "maxCount");
        labels.put("LABEL_PROPERTY", "label");
        labels.put("MEMBER_OF_PROPERTY", "member_of");
        labels.put("CORE_SCOPE", "Core");
        List<Tuple> tuples = Core.seedTuples();

        Map<String, String> ids = new LinkedHashMap<>();
        for (Field f : Core.class.getFields()) {
            if (Modifier.isStatic(f.getModifiers())
                    && f.get(null) instanceof String value
                    && value.startsWith(Core.SEED_ID + "/")) {
                ids.put(f.getName(), value);
            }
        }

        assertEquals(labels.keySet(), ids.keySet());
        for (Map.Entry<String, String> e : labels.entrySet()) {
            assertEquals(Core.SEED_ID + "/" + createIndex(tuples, e.getValue()), ids.get(e.getKey()), e.getKey());
        }
        assertEquals(tuples, Core.seedTuples());
    }

    @Test
    void seedHoldsNoDomainWord() {
        Set<String> labels = new HashSet<>();
        for (Tuple t : Core.seedTuples()) {
            if (t.attribute().equals(Optional.of(Core.LABEL))) {
                labels.add(((Value.Text) t.value().orElseThrow()).v());
            }
        }

        assertEquals(
                Set.of(
                        "Class", "Property", "Datatype", "Text", "Number", "Instant", "Scope", "System",
                        "Container", "Component", "Surface", "Datastore", "Event", "Actor", "Person", "Agent",
                        "type", "subClassOf", "domain", "range", "maxCount", "label", "member_of", "Core"),
                labels);
    }

    /** The index of the create tuple of the thing whose label is {@code label}. */
    private static int createIndex(List<Tuple> tuples, String label) {
        for (Tuple t : tuples) {
            if (t.attribute().equals(Optional.of(Core.LABEL))
                    && t.value().equals(Optional.of(new Value.Text(label)))) {
                Identity named = t.identity();
                for (int i = 0; i < tuples.size(); i++) {
                    if (tuples.get(i).attribute().isEmpty() && tuples.get(i).identity().equals(named)) {
                        return i;
                    }
                }
            }
        }
        throw new AssertionError("no thing labelled " + label);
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
