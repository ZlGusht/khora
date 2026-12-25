package khora.sdk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import khora.engine.Engine;
import khora.engine.LoggedEvent;
import khora.event.Action.Answer;
import khora.event.Action.Assert;
import khora.event.Action.Read;
import khora.event.Actor;
import khora.event.Emitted;
import khora.event.Event;
import khora.event.EventId;
import khora.event.Identity.Id;
import khora.event.Identity.Temp;
import khora.event.Query;
import khora.event.Query.ByType;
import khora.event.Value.Ref;
import khora.event.Value.Text;
import khora.graph.Graph;
import khora.graph.GraphSurface;
import khora.log.file.FileEventLog;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class KhoraTest {

    private static final Instant T = Instant.parse("2026-12-18T10:00:00Z");
    private static final Actor GRAPH = new Actor("graph", Optional.empty());
    private static final Actor ME = new Actor("me", Optional.empty());

    /** The assert that creates the class of the notes, with a fixed id so the class id is a constant. */
    private static final Event NOTE_CLASS = new Event(
            new EventId(UUID.fromString("00000000-0000-7000-8000-00000000000b")),
            Optional.empty(), Optional.empty(), Optional.empty(),
            new Emitted(ME, new Assert(new Tuples().create("_:Note").set("_:Note", "label", new Text("Note")).build())));
    private static final String NOTE = NOTE_CLASS.id() + "/0";
    private static final Query Q = new ByType(NOTE, Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());

    @TempDir
    Path dir;

    private FileEventLog log;
    private Engine engine;
    private Khora khora;

    private void start() {
        log = new FileEventLog(dir.resolve("events.jsonl"));
        Clock clock = Clock.fixed(T, ZoneOffset.UTC);
        engine = new Engine(log, clock);
        engine.register(new GraphSurface(new Graph(), engine, GRAPH), 1);
        khora = new Khora(engine, ME, clock);
        engine.register(khora, engine.lastPosition() + 1);
        engine.emit(null, NOTE_CLASS);
    }

    /** One note: a thing of the class {@link #NOTE}, which {@link #NOTE_CLASS} creates at position 1. */
    private static List<khora.event.Tuple> note() {
        return new Tuples().create("_:n").set("_:n", "type", new Ref(new Id(NOTE))).build();
    }

    @Test
    void unknownTempNameIsRefused() {
        start();
        Tuples t = new Tuples().create("_:meal").set("_:meal", "contains", new Ref(new Temp("_:oatz")));
        assertThrows(IllegalArgumentException.class, t::build);
        assertThrows(IllegalArgumentException.class, () -> new Tuples().set("_:x", "label", new Text("note")).build());
        assertEquals(1, engine.lastPosition());
    }

    @Test
    void assertReturnsPosition() {
        start();
        Receipt r = khora.assertTuples(note(), Optional.of(T));
        assertEquals(2, r.position());
        assertEquals(7, r.id().value().version());
        LoggedEvent logged = log.readFrom(2).getFirst();
        assertEquals(r.id(), logged.event().id());
        assertEquals(ME, logged.event().body().by());
        assertEquals(Optional.of(T), logged.event().occurred());
        assertInstanceOf(Assert.class, logged.event().body().action());
    }

    @Test
    void queryGoesThroughTheLog() {
        start();
        Receipt r = khora.assertTuples(note(), Optional.empty());
        khora.event.Result result = khora.query(Q, r.position());
        assertEquals(1, result.things().size());

        List<LoggedEvent> events = log.readFrom(2);
        assertEquals(3, events.size());
        assertInstanceOf(Assert.class, events.get(0).event().body().action());
        assertInstanceOf(Read.class, events.get(1).event().body().action());
        Answer answer = assertInstanceOf(Answer.class, events.get(2).event().body().action());
        assertEquals(Optional.of(events.get(1).event().id()), events.get(2).event().trigger());
        assertEquals(result, answer.result());
    }

    @Test
    void atLeastAheadOfLogFails() {
        start();
        khora.assertTuples(note(), Optional.empty());
        assertThrows(IllegalStateException.class, () -> khora.query(Q, 99));
        assertEquals(2, engine.lastPosition());
    }

    @Test
    void atLeastIsCheckedAgainstWhatTheGraphApplied() {
        log = new FileEventLog(dir.resolve("events.jsonl"));
        Clock clock = Clock.fixed(T, ZoneOffset.UTC);
        engine = new Engine(log, clock);
        GraphSurface graph = new GraphSurface(new Graph(), engine, GRAPH);
        engine.register(graph, 1);
        khora = new Khora(engine, ME, clock, graph::appliedPosition);
        engine.register(khora, engine.lastPosition() + 1);
        engine.emit(null, NOTE_CLASS);
        Receipt r = khora.assertTuples(note(), Optional.empty());
        assertEquals(1, khora.query(Q, r.position()).things().size());

        // Another writer appends to the file; the engine's log is ahead of the graph.
        new FileEventLog(dir.resolve("events.jsonl")).append(log.readFrom(1).getFirst().event());
        long last = engine.lastPosition();
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> khora.query(Q, last));
        assertEquals(true, e.getMessage().contains(String.valueOf(last)), e.getMessage());
        assertEquals(last, engine.lastPosition());
    }

    @Test
    void queryWithoutAnAnswerFails() {
        log = new FileEventLog(dir.resolve("events.jsonl"));
        Clock clock = Clock.fixed(T, ZoneOffset.UTC);
        engine = new Engine(log, clock);
        khora = new Khora(engine, ME, clock);
        engine.register(khora, 1);
        assertThrows(IllegalStateException.class, () -> khora.query(Q, 0));
    }

    @Test
    void successiveQueriesEachGetTheirOwnAnswer() {
        start();
        Receipt first = khora.assertTuples(note(), Optional.empty());
        khora.event.Result one = khora.query(Q, first.position());
        Receipt second = khora.assertTuples(note(), Optional.empty());
        khora.event.Result two = khora.query(Q, second.position());

        assertEquals(1, one.things().size());
        assertEquals(2, two.things().size());
        List<LoggedEvent> events = log.readFrom(2);
        // after the class: assert, read, answer, assert, read, answer
        assertEquals(6, events.size());
        assertEquals(Optional.of(events.get(4).event().id()), events.get(5).event().trigger());
        assertEquals(two, assertInstanceOf(Answer.class, events.get(5).event().body().action()).result());
        assertEquals(one, assertInstanceOf(Answer.class, events.get(2).event().body().action()).result());
    }
}
