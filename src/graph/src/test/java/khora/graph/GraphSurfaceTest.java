package khora.graph;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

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
import khora.event.Query.ByKind;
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

    private static List<Event> answers(ListLog log) {
        return log.events.stream()
                .map(LoggedEvent::event)
                .filter(e -> e.body().action() instanceof Answer)
                .toList();
    }
}
