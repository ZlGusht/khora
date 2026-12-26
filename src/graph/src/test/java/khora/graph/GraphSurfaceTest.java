package khora.graph;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import khora.engine.Engine;
import khora.engine.EventLog;
import khora.engine.LoggedEvent;
import khora.event.Action.Answer;
import khora.event.Action.Read;
import khora.event.Actor;
import khora.event.Emitted;
import khora.event.Event;
import khora.event.EventId;
import khora.event.EventJson;
import khora.event.Identity.Id;
import khora.event.Identity.Temp;
import khora.event.Query.ByType;
import khora.event.Result;
import khora.event.Tuple;
import khora.event.Value;
import khora.event.Value.Ref;
import khora.event.Value.Text;
import khora.ontology.Core;
import org.junit.jupiter.api.Test;

class GraphSurfaceTest {

    private static final Instant T = Instant.parse("2026-12-18T10:00:00Z");
    private static final Actor GRAPH = new Actor("graph", Optional.empty());

    /** An event log kept in a list. */
    static final class ListLog implements EventLog {
        final List<LoggedEvent> events = new ArrayList<>();

        @Override
        public long append(Event e) {
            events.add(new LoggedEvent(events.size() + 1, e));
            return events.size();
        }

        @Override
        public List<LoggedEvent> readFrom(long position) {
            return List.copyOf(events.subList((int) Math.min(position - 1, events.size()), events.size()));
        }

        @Override
        public long lastPosition() {
            return events.size();
        }
    }

    /** Emits the core seed and the test ontology, so the meal's type exists: positions 1 and 2. */
    private static void prelude(Engine engine) {
        engine.emit((e, d) -> {}, Core.seed(GraphTest.ME));
        engine.emit((e, d) -> {}, GraphTest.ontology());
    }

    @Test
    void answersLiveReadsOnly() {
        ListLog log = new ListLog();
        Engine engine = new Engine(log, Clock.fixed(T, ZoneOffset.UTC));
        engine.register(new GraphSurface(new Graph(), engine, GRAPH), 1);
        List<LoggedEvent> seen = new ArrayList<>();
        engine.register((e, d) -> seen.add(e), 1);
        prelude(engine);

        engine.emit((e, d) -> {}, GraphTest.oatmeal());
        Event read = new Event(
                EventId.next(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                new Emitted(GraphTest.ME, new Read(GraphTest.all(GraphTest.MEAL))));
        engine.emit((e, d) -> {}, read);

        List<Event> answers = answers(log);
        assertEquals(1, answers.size());
        Event answer = answers.getFirst();
        assertEquals(Optional.of(read.id()), answer.trigger());
        assertEquals(GRAPH, answer.body().by());
        assertEquals(Optional.of(T), answer.recorded());
        assertEquals(1, assertInstanceOf(Answer.class, answer.body().action()).things().size());
        assertEquals(5, seen.size());

        long before = log.lastPosition();
        engine.register(new GraphSurface(new Graph(), engine, GRAPH), 1);

        assertEquals(before, log.lastPosition());
        assertEquals(1, answers(log).size());
    }

    /** Emits a read of every meal and returns its logged Answer. */
    private static Event readMeals(Engine engine, ListLog log) {
        engine.emit((e, d) -> {}, new Event(EventId.next(), Optional.empty(), Optional.empty(), Optional.empty(),
                new Emitted(GraphTest.ME, new Read(GraphTest.all(GraphTest.MEAL)))));
        return answers(log).getLast();
    }

    @Test
    void answerHoldsPositionAndIdsNotValues() {
        ListLog log = new ListLog();
        Engine engine = new Engine(log, Clock.fixed(T, ZoneOffset.UTC));
        engine.register(new GraphSurface(new Graph(), engine, GRAPH), 1);
        prelude(engine);
        Event meal = GraphTest.oatmeal();
        engine.emit((e, d) -> {}, meal);

        Event answer = readMeals(engine, log);

        // The meal's statements, then those of its ref targets: the class Meal (its type), then the oats.
        String m = meal.id().toString();
        String o = GraphTest.ONTOLOGY_ID.toString();
        assertEquals(new Answer(4, List.of(m + "/0"),
                        List.of(m + "/1", m + "/2", m + "/3", m + "/4", o + "/2", o + "/3", m + "/6", m + "/7")),
                answer.body().action());
        assertFalse(EventJson.write(answer).contains("\"attributes\""), EventJson.write(answer));
    }

    @Test
    void answerPositionStopsBeforeALineTheGraphDidNotSee() {
        ListLog log = new ListLog();
        Engine engine = new Engine(log, Clock.fixed(T, ZoneOffset.UTC));
        GraphSurface surface = new GraphSurface(new Graph(), engine, GRAPH);
        engine.register(surface, 1);
        prelude(engine);
        // Another process appends at position 3; the graph never receives it.
        log.append(GraphTest.oatmeal());

        Event answer = readMeals(engine, log);

        assertEquals(2, ((Answer) answer.body().action()).position());
        assertEquals(2, surface.appliedPosition());
    }

    @Test
    void retractedAfterAnswerStillShowsInThatAnswer() {
        ListLog log = new ListLog();
        Engine engine = new Engine(log, Clock.fixed(T, ZoneOffset.UTC));
        Graph graph = new Graph();
        engine.register(new GraphSurface(graph, engine, GRAPH), 1);
        prelude(engine);
        Event meal = GraphTest.oatmeal();
        engine.emit((e, d) -> {}, meal);
        Answer seen = (Answer) readMeals(engine, log).body().action();

        engine.emit((e, d) -> {}, GraphTest.assertOf(List.of(GraphTest.retract(meal.id() + "/4"))));

        List<Value> grams = List.of(new Value.Number(new BigDecimal(100)));
        assertEquals(grams, Result.of(seen, graph).things().getFirst().attributes().get("grams"));
        assertNull(graph.query(GraphTest.all(GraphTest.MEAL)).things().getFirst().attributes().get("grams"));
    }

    /** An assert the graph refuses: a ref to a thing no assert created. */
    private static Event poisoned() {
        return GraphTest.assertOf(List.of(
                GraphTest.create("_:m"),
                GraphTest.tuple("_:m", "contains", new Ref(new Id("bogus/0")))));
    }

    /** An assert the graph refuses: {@code retracted} on a temp name (the CLI case in the final review). */
    private static Event retractedOnTemp() {
        return GraphTest.assertOf(List.of(
                GraphTest.create("_:n"),
                new Tuple(new Temp("_:n"), Optional.of("retracted"), Optional.of(new Text("true")))));
    }

    private static ByType meals() {
        return GraphTest.all(GraphTest.MEAL);
    }

    @Test
    void refusedLiveAssertIsSkippedAndRecorded() {
        ListLog log = new ListLog();
        Engine engine = new Engine(log, Clock.fixed(T, ZoneOffset.UTC));
        Graph graph = new Graph();
        GraphSurface surface = new GraphSurface(graph, engine, GRAPH);
        engine.register(surface, 1);
        prelude(engine);

        Event bad = poisoned();
        Event alsoBad = retractedOnTemp();
        engine.emit((e, d) -> {}, bad);
        engine.emit((e, d) -> {}, alsoBad);
        engine.emit((e, d) -> {}, GraphTest.oatmeal());

        assertEquals(List.of(bad.id(), alsoBad.id()), List.copyOf(surface.refused().keySet()));
        assertTrue(surface.refused().get(bad.id()).contains("bogus/0"), surface.refused().toString());
        assertEquals(1, graph.query(meals()).things().size());
        assertTrue(graph.query(GraphTest.all(Core.PERSON)).things().isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> surface.refused().clear());
    }

    @Test
    void refusedAssertIsSkippedOnCatchUpEveryTime() {
        ListLog log = new ListLog();
        Engine engine = new Engine(log, Clock.fixed(T, ZoneOffset.UTC));
        prelude(engine);
        Event bad = poisoned();
        Event alsoBad = retractedOnTemp();
        engine.emit((e, d) -> {}, bad);
        engine.emit((e, d) -> {}, GraphTest.oatmeal());
        engine.emit((e, d) -> {}, alsoBad);

        for (int run = 0; run < 2; run++) {
            Graph graph = new Graph();
            GraphSurface surface = new GraphSurface(graph, engine, GRAPH);
            engine.register(surface, 1);

            assertEquals(List.of(bad.id(), alsoBad.id()), List.copyOf(surface.refused().keySet()));
            assertEquals(1 + run, graph.query(meals()).things().size());

            engine.emit((e, d) -> {}, GraphTest.oatmeal());
            assertEquals(2 + run, graph.query(meals()).things().size());
        }
    }

    @Test
    void retractingAnUnknownStatementIsSkippedAndRecorded() {
        ListLog log = new ListLog();
        Engine engine = new Engine(log, Clock.fixed(T, ZoneOffset.UTC));
        Graph graph = new Graph();
        GraphSurface surface = new GraphSurface(graph, engine, GRAPH);
        engine.register(surface, 1);
        prelude(engine);
        Event meal = GraphTest.oatmeal();
        engine.emit((e, d) -> {}, meal);

        String missing = meal.id() + "/99";
        Event bad = GraphTest.assertOf(List.of(
                new Tuple(new Id(missing), Optional.of("retracted"), Optional.of(new Text("true")))));
        engine.emit((e, d) -> {}, bad);

        assertEquals(List.of(bad.id()), List.copyOf(surface.refused().keySet()));
        assertTrue(surface.refused().get(bad.id()).contains(missing), surface.refused().toString());
        assertEquals(4, log.lastPosition());
        assertEquals(1, graph.query(meals()).things().size());
    }

    @Test
    void appliedPositionFollowsWhatTheGraphHasSeen() {
        ListLog log = new ListLog();
        Engine engine = new Engine(log, Clock.fixed(T, ZoneOffset.UTC));
        prelude(engine);
        engine.emit((e, d) -> {}, GraphTest.oatmeal());
        engine.emit((e, d) -> {}, poisoned());

        GraphSurface surface = new GraphSurface(new Graph(), engine, GRAPH);
        assertEquals(0, surface.appliedPosition());
        engine.register(surface, 1);
        assertEquals(4, surface.appliedPosition());

        engine.emit((e, d) -> {}, GraphTest.oatmeal());
        assertEquals(5, surface.appliedPosition());

        Event read = new Event(EventId.next(), Optional.empty(), Optional.empty(), Optional.empty(),
                new Emitted(GraphTest.ME, new Read(meals())));
        engine.emit((e, d) -> {}, read);
        // The read at 6 and the graph's own answer at 7.
        assertEquals(7, log.lastPosition());
        assertEquals(7, surface.appliedPosition());
    }

    @Test
    void appliedPositionLagsWhileEventsWait() {
        ListLog log = new ListLog();
        Engine engine = new Engine(log, Clock.fixed(T, ZoneOffset.UTC));
        GraphSurface surface = new GraphSurface(new Graph(), engine, GRAPH);
        engine.register(surface, 1);
        // Appended behind the engine's back, as another process would.
        log.append(GraphTest.oatmeal());

        assertEquals(1, log.lastPosition());
        assertEquals(0, surface.appliedPosition());
    }

    private static List<Event> answers(ListLog log) {
        return log.events.stream()
                .map(LoggedEvent::event)
                .filter(e -> e.body().action() instanceof Answer)
                .toList();
    }
}
