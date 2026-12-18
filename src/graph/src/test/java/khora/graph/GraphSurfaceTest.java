package khora.graph;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
import khora.event.Identity.Id;
import khora.event.Identity.Temp;
import khora.event.Query.ByKind;
import khora.event.Tuple;
import khora.event.Value.Ref;
import khora.event.Value.Text;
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

    @Test
    void answersLiveReadsOnly() {
        ListLog log = new ListLog();
        Engine engine = new Engine(log, Clock.fixed(T, ZoneOffset.UTC));
        engine.register(new GraphSurface(new Graph(), engine, GRAPH), 1);
        List<LoggedEvent> seen = new ArrayList<>();
        engine.register((e, d) -> seen.add(e), 1);

        engine.emit((e, d) -> {}, GraphTest.oatmeal());
        Event read = new Event(
                EventId.next(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                new Emitted(GraphTest.ME, new Read(new ByKind("Meal", Optional.empty(), Optional.empty(), Optional.empty()))));
        engine.emit((e, d) -> {}, read);

        List<Event> answers = answers(log);
        assertEquals(1, answers.size());
        Event answer = answers.getFirst();
        assertEquals(Optional.of(read.id()), answer.trigger());
        assertEquals(GRAPH, answer.body().by());
        assertEquals(Optional.of(T), answer.recorded());
        assertEquals(1, assertInstanceOf(Answer.class, answer.body().action()).result().things().size());
        assertEquals(3, seen.size());

        long before = log.lastPosition();
        engine.register(new GraphSurface(new Graph(), engine, GRAPH), 1);

        assertEquals(before, log.lastPosition());
        assertEquals(1, answers(log).size());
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

    private static ByKind kind(String k) {
        return new ByKind(k, Optional.empty(), Optional.empty(), Optional.empty());
    }

    @Test
    void refusedLiveAssertIsSkippedAndRecorded() {
        ListLog log = new ListLog();
        Engine engine = new Engine(log, Clock.fixed(T, ZoneOffset.UTC));
        Graph graph = new Graph();
        GraphSurface surface = new GraphSurface(graph, engine, GRAPH);
        engine.register(surface, 1);

        Event bad = poisoned();
        Event alsoBad = retractedOnTemp();
        engine.emit((e, d) -> {}, bad);
        engine.emit((e, d) -> {}, alsoBad);
        engine.emit((e, d) -> {}, GraphTest.oatmeal());

        assertEquals(List.of(bad.id(), alsoBad.id()), List.copyOf(surface.refused().keySet()));
        assertTrue(surface.refused().get(bad.id()).contains("bogus/0"), surface.refused().toString());
        assertEquals(1, graph.query(kind("Meal")).things().size());
        assertTrue(graph.query(kind("Note")).things().isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> surface.refused().clear());
    }

    @Test
    void refusedAssertIsSkippedOnCatchUpEveryTime() {
        ListLog log = new ListLog();
        Engine engine = new Engine(log, Clock.fixed(T, ZoneOffset.UTC));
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
            assertEquals(1 + run, graph.query(kind("Meal")).things().size());

            engine.emit((e, d) -> {}, GraphTest.oatmeal());
            assertEquals(2 + run, graph.query(kind("Meal")).things().size());
        }
    }

    @Test
    void retractingAnUnknownStatementIsSkippedAndRecorded() {
        ListLog log = new ListLog();
        Engine engine = new Engine(log, Clock.fixed(T, ZoneOffset.UTC));
        Graph graph = new Graph();
        GraphSurface surface = new GraphSurface(graph, engine, GRAPH);
        engine.register(surface, 1);
        Event meal = GraphTest.oatmeal();
        engine.emit((e, d) -> {}, meal);

        String missing = meal.id() + "/99";
        Event bad = GraphTest.assertOf(List.of(
                new Tuple(new Id(missing), Optional.of("retracted"), Optional.of(new Text("true")))));
        engine.emit((e, d) -> {}, bad);

        assertEquals(List.of(bad.id()), List.copyOf(surface.refused().keySet()));
        assertTrue(surface.refused().get(bad.id()).contains(missing), surface.refused().toString());
        assertEquals(2, log.lastPosition());
        assertEquals(1, graph.query(kind("Meal")).things().size());
    }

    @Test
    void appliedPositionFollowsWhatTheGraphHasSeen() {
        ListLog log = new ListLog();
        Engine engine = new Engine(log, Clock.fixed(T, ZoneOffset.UTC));
        engine.emit((e, d) -> {}, GraphTest.oatmeal());
        engine.emit((e, d) -> {}, poisoned());

        GraphSurface surface = new GraphSurface(new Graph(), engine, GRAPH);
        assertEquals(0, surface.appliedPosition());
        engine.register(surface, 1);
        assertEquals(2, surface.appliedPosition());

        engine.emit((e, d) -> {}, GraphTest.oatmeal());
        assertEquals(3, surface.appliedPosition());

        Event read = new Event(EventId.next(), Optional.empty(), Optional.empty(), Optional.empty(),
                new Emitted(GraphTest.ME, new Read(kind("Meal"))));
        engine.emit((e, d) -> {}, read);
        // The read at 4 and the graph's own answer at 5.
        assertEquals(5, log.lastPosition());
        assertEquals(5, surface.appliedPosition());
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
