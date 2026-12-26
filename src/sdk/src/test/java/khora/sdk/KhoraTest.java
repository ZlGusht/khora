package khora.sdk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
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
import khora.event.Result;
import khora.event.Result.Thing;
import khora.event.Value.Ref;
import khora.event.Value.Text;
import khora.graph.Graph;
import khora.graph.GraphSurface;
import khora.log.file.FileEventLog;
import khora.ontology.Core;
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
    private Graph g;

    private void start() {
        log = new FileEventLog(dir.resolve("events.jsonl"));
        Clock clock = Clock.fixed(T, ZoneOffset.UTC);
        engine = new Engine(log, clock);
        g = new Graph();
        engine.register(new GraphSurface(g, engine, GRAPH), 1);
        khora = new Khora(engine, ME, clock, g);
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
        Result result = khora.query(Q, r.position());
        assertEquals(1, result.things().size());

        List<LoggedEvent> events = log.readFrom(2);
        assertEquals(3, events.size());
        assertInstanceOf(Assert.class, events.get(0).event().body().action());
        assertInstanceOf(Read.class, events.get(1).event().body().action());
        Answer answer = assertInstanceOf(Answer.class, events.get(2).event().body().action());
        assertEquals(Optional.of(events.get(1).event().id()), events.get(2).event().trigger());
        assertEquals(result, Result.of(answer, g));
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
        Graph g = new Graph();
        GraphSurface graph = new GraphSurface(g, engine, GRAPH);
        engine.register(graph, 1);
        khora = new Khora(engine, ME, clock, g, graph::appliedPosition);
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
        khora = new Khora(engine, ME, clock, id -> Optional.empty());
        engine.register(khora, 1);
        assertThrows(IllegalStateException.class, () -> khora.query(Q, 0));
    }

    @Test
    void successiveQueriesEachGetTheirOwnAnswer() {
        start();
        Receipt first = khora.assertTuples(note(), Optional.empty());
        Result one = khora.query(Q, first.position());
        Receipt second = khora.assertTuples(note(), Optional.empty());
        Result two = khora.query(Q, second.position());

        assertEquals(1, one.things().size());
        assertEquals(2, two.things().size());
        List<LoggedEvent> events = log.readFrom(2);
        // after the class: assert, read, answer, assert, read, answer
        assertEquals(6, events.size());
        assertEquals(Optional.of(events.get(4).event().id()), events.get(5).event().trigger());
        assertEquals(two, Result.of(assertInstanceOf(Answer.class, events.get(5).event().body().action()), g));
        assertEquals(one, Result.of(assertInstanceOf(Answer.class, events.get(2).event().body().action()), g));
    }

    @Test
    void queryResultIsRebuiltFromTheAnswer() {
        start();
        Receipt r = khora.assertTuples(new Tuples().create("_:n").set("_:n", "type", new Ref(new Id(NOTE)))
                .set("_:n", "label", new Text("first")).build(), Optional.empty());

        Result result = khora.query(Q, r.position());

        Thing noteClass = new Thing(NOTE, Map.of("label", List.of(new Text("Note"))), Map.of());
        assertEquals(List.of(new Thing(r.id() + "/0",
                        Map.of("type", List.of(new Ref(new Id(NOTE))), "label", List.of(new Text("first"))),
                        Map.of(NOTE, noteClass))),
                result.things());
    }

    // ---- the checked handle ----

    private Graph graph;
    private Khora checked;

    /** A seeded log, and a checked handle in the core scope; the test ontology is one class, Note, with a body. */
    private void startChecked() {
        log = new FileEventLog(dir.resolve("events.jsonl"));
        Clock clock = Clock.fixed(T, ZoneOffset.UTC);
        engine = new Engine(log, clock);
        graph = new Graph();
        GraphSurface surface = new GraphSurface(graph, engine, GRAPH);
        engine.register(surface, 1);
        engine.emit(null, Core.seed(GRAPH));
        checked = new Khora(engine, ME, clock, graph, surface::appliedPosition, graph, Optional.of(Core.CORE_SCOPE));
        engine.register(checked, engine.lastPosition() + 1);
        checked.assertTuples(new Tuples()
                .create("_:Note").set("_:Note", "type", new Ref(new Id(Core.CLASS)))
                .set("_:Note", "label", new Text("Note"))
                .create("_:body").set("_:body", "type", new Ref(new Id(Core.PROPERTY)))
                .set("_:body", "label", new Text("body"))
                .set("_:body", "domain", new Ref(new Temp("_:Note")))
                .set("_:body", "range", new Ref(new Id(Core.TEXT)))
                .build(), Optional.empty());
    }

    private String noteClass() {
        return graph.classNamed("Note").orElseThrow();
    }

    @Test
    void refusedAssertEmitsNothing() {
        startChecked();
        long before = engine.lastPosition();
        List<khora.event.Tuple> bad = new Tuples().create("_:n").set("_:n", "type", new Ref(new Id(noteClass())))
                .set("_:n", "colour", new Text("red")).build();
        RefusedException e = assertThrows(RefusedException.class, () -> checked.assertTuples(bad, Optional.empty()));
        assertEquals(1, e.refusals().size());
        assertEquals(2, e.refusals().getFirst().tupleIndex());
        assertEquals(before, engine.lastPosition());
    }

    @Test
    void acceptedAssertIsLogged() {
        startChecked();
        long before = engine.lastPosition();
        Receipt r = checked.assertTuples(new Tuples().create("_:n").set("_:n", "type", new Ref(new Id(noteClass())))
                .set("_:n", "body", new Text("hello")).build(), Optional.empty());
        assertEquals(before + 1, r.position());
        assertInstanceOf(Assert.class, log.readFrom(r.position()).getFirst().event().body().action());
    }

    @Test
    void defaultScopeIsAddedToCreatedThings() {
        startChecked();
        Receipt r = checked.assertTuples(new Tuples().create("_:n").set("_:n", "type", new Ref(new Id(noteClass())))
                .build(), Optional.empty());
        Assert a = (Assert) log.readFrom(r.position()).getFirst().event().body().action();
        assertEquals(3, a.tuples().size());
        khora.event.Tuple scope = a.tuples().getLast();
        assertEquals(Optional.of("member_of"), scope.attribute());
        assertEquals(Optional.of(new Ref(new Id(Core.CORE_SCOPE))), scope.value());
    }

    @Test
    void anExplicitScopeIsKept() {
        startChecked();
        Receipt r = checked.assertTuples(new Tuples().create("_:n").set("_:n", "type", new Ref(new Id(noteClass())))
                .set("_:n", "member_of", new Ref(new Id(Core.CORE_SCOPE))).build(), Optional.empty());
        Assert a = (Assert) log.readFrom(r.position()).getFirst().event().body().action();
        assertEquals(3, a.tuples().size());
    }

    @Test
    void forSystemActsAsTheSystem() {
        startChecked();
        Clock clock = Clock.fixed(T, ZoneOffset.UTC);
        Khora system = Khora.forSystem(engine, "ingest", clock, graph, engine::lastPosition, graph, Core.CORE_SCOPE);
        engine.register(system, engine.lastPosition() + 1);
        Receipt r = system.assertTuples(new Tuples().create("_:n").set("_:n", "type", new Ref(new Id(noteClass())))
                .build(), Optional.empty());
        assertEquals("system:ingest", log.readFrom(r.position()).getFirst().event().body().by().id());
    }

    private List<khora.event.Tuple> checkedNote(String body) {
        return new Tuples().create("_:n").set("_:n", "type", new Ref(new Id(noteClass())))
                .set("_:n", "body", new Text(body)).build();
    }

    @Test
    void assertAllEmitsEveryDraft() {
        startChecked();
        long before = engine.lastPosition();
        Instant earlier = Instant.parse("2026-12-17T08:00:00Z");

        List<Receipt> receipts = checked.assertAll(List.of(
                new Draft(checkedNote("one"), Optional.of(earlier)),
                new Draft(checkedNote("two"), Optional.empty()),
                new Draft(checkedNote("three"), Optional.of(T))));

        assertEquals(List.of(before + 1, before + 2, before + 3), receipts.stream().map(Receipt::position).toList());
        assertEquals(3, receipts.stream().map(Receipt::id).distinct().count());
        assertEquals(before + 3, engine.lastPosition());
        List<LoggedEvent> logged = log.readFrom(before + 1);
        assertEquals(receipts.stream().map(Receipt::id).toList(), logged.stream().map(l -> l.event().id()).toList());
        assertEquals(List.of(Optional.of(earlier), Optional.<Instant>empty(), Optional.of(T)),
                logged.stream().map(l -> l.event().occurred()).toList());
        for (LoggedEvent l : logged) {
            assertInstanceOf(Assert.class, l.event().body().action());
            assertEquals(ME, l.event().body().by());
        }
        for (Receipt r : receipts) {
            assertTrue(graph.isThing(r.id() + "/0"), "the graph applied " + r.id());
        }
    }

    @Test
    void assertAllOnAnUncheckedHandleEmitsTheGroup() {
        start();

        List<Receipt> receipts = khora.assertAll(List.of(
                new Draft(note(), Optional.empty()), new Draft(note(), Optional.of(T))));

        assertEquals(List.of(2L, 3L), receipts.stream().map(Receipt::position).toList());
        Assert a = (Assert) log.readFrom(2).getFirst().event().body().action();
        assertEquals(note(), a.tuples());
    }

    @Test
    void assertAllOfNothingEmitsNothing() {
        startChecked();
        long before = engine.lastPosition();

        assertEquals(List.of(), checked.assertAll(List.of()));
        assertEquals(before, engine.lastPosition());
    }

    @Test
    void aRefusedDraftEmitsNothing() {
        startChecked();
        long before = engine.lastPosition();
        List<khora.event.Tuple> bad = new Tuples().create("_:n").set("_:n", "type", new Ref(new Id(noteClass())))
                .set("_:n", "colour", new Text("red")).build();

        RefusedException e = assertThrows(RefusedException.class, () -> checked.assertAll(List.of(
                new Draft(checkedNote("one"), Optional.empty()),
                new Draft(checkedNote("two"), Optional.empty()),
                new Draft(bad, Optional.empty()),
                new Draft(bad, Optional.empty()))));

        assertEquals(OptionalInt.of(2), e.draft());
        assertEquals(1, e.refusals().size());
        assertEquals(2, e.refusals().getFirst().tupleIndex());
        assertTrue(e.getMessage().startsWith("refused: draft 2:"), e.getMessage());
        assertTrue(e.getMessage().contains("\n  tuple 2: "), e.getMessage());
        assertEquals(before, engine.lastPosition());
    }

    @Test
    void aSingleAssertRefusalNamesNoDraft() {
        startChecked();
        List<khora.event.Tuple> bad = new Tuples().create("_:n").set("_:n", "type", new Ref(new Id(noteClass())))
                .set("_:n", "colour", new Text("red")).build();

        RefusedException e = assertThrows(RefusedException.class, () -> checked.assertTuples(bad, Optional.empty()));

        assertEquals(OptionalInt.empty(), e.draft());
        assertTrue(e.getMessage().startsWith("refused:\n  tuple 2: "), e.getMessage());
    }

    @Test
    void aDraftReferringToAnotherDraftsThingIsRefused() {
        startChecked();
        long before = engine.lastPosition();
        // Before the group is emitted, a draft can name another draft's thing only by that draft's temp name.
        List<khora.event.Tuple> other = List.of(
                new khora.event.Tuple(new Temp("_:n"), Optional.of("body"), Optional.of(new Text("more"))));

        RefusedException e = assertThrows(RefusedException.class, () -> checked.assertAll(List.of(
                new Draft(checkedNote("one"), Optional.empty()),
                new Draft(other, Optional.empty()))));

        assertEquals(OptionalInt.of(1), e.draft());
        assertTrue(e.refusals().getFirst().reason().contains("unknown thing"), e.getMessage());
        assertEquals(before, engine.lastPosition());
        List<khora.event.Tuple> together = new ArrayList<>(checkedNote("one"));
        together.addAll(other);
        assertEquals(before + 1, checked.assertAll(List.of(new Draft(together, Optional.empty()))).getFirst().position(),
                "within one draft it works as before");
    }

    @Test
    void assertAllAddsTheDefaultScope() {
        startChecked();
        List<khora.event.Tuple> scoped = new Tuples().create("_:n").set("_:n", "type", new Ref(new Id(noteClass())))
                .set("_:n", "member_of", new Ref(new Id(Core.CORE_SCOPE))).build();

        List<Receipt> receipts = checked.assertAll(List.of(
                new Draft(new Tuples().create("_:n").set("_:n", "type", new Ref(new Id(noteClass()))).build(),
                        Optional.empty()),
                new Draft(scoped, Optional.empty())));

        Assert first = (Assert) log.readFrom(receipts.get(0).position()).getFirst().event().body().action();
        assertEquals(3, first.tuples().size());
        khora.event.Tuple scope = first.tuples().getLast();
        assertEquals(Optional.of("member_of"), scope.attribute());
        assertEquals(Optional.of(new Ref(new Id(Core.CORE_SCOPE))), scope.value());
        Assert second = (Assert) log.readFrom(receipts.get(1).position()).getFirst().event().body().action();
        assertEquals(3, second.tuples().size());
    }

    /** Adds a {@code title} property of Note with {@code maxCount 1}. */
    private void addTitleProperty() {
        checked.assertTuples(new Tuples()
                .create("_:title").set("_:title", "type", new Ref(new Id(Core.PROPERTY)))
                .set("_:title", "label", new Text("title"))
                .set("_:title", "domain", new Ref(new Id(noteClass())))
                .set("_:title", "range", new Ref(new Id(Core.TEXT)))
                .set("_:title", "maxCount", new khora.event.Value.Number(java.math.BigDecimal.ONE))
                .build(), Optional.empty());
    }

    private static List<khora.event.Tuple> title(String thing, String text) {
        return List.of(new khora.event.Tuple(new Id(thing), Optional.of("title"), Optional.of(new Text(text))));
    }

    @Test
    void twoDraftsAboutTheSameStoredThingAreRefused() {
        startChecked();
        addTitleProperty();
        String note = checked.assertTuples(checkedNote("one"), Optional.empty()).id() + "/0";
        long before = engine.lastPosition();

        RefusedException e = assertThrows(RefusedException.class, () -> checked.assertAll(List.of(
                new Draft(title(note, "a"), Optional.empty()),
                new Draft(title(note, "b"), Optional.empty()))));

        assertEquals(OptionalInt.of(1), e.draft());
        assertEquals(1, e.refusals().size());
        assertEquals(0, e.refusals().getFirst().tupleIndex());
        assertEquals(note + " is also stated by draft 0 of this group", e.refusals().getFirst().reason());
        assertEquals(before, engine.lastPosition());
    }

    @Test
    void twoDraftsRetractingTheSameStatementAreRefused() {
        startChecked();
        String body = checked.assertTuples(checkedNote("one"), Optional.empty()).id() + "/2";
        long before = engine.lastPosition();
        List<khora.event.Tuple> retract = new Tuples().retract(body).build();

        RefusedException e = assertThrows(RefusedException.class, () -> checked.assertAll(List.of(
                new Draft(checkedNote("two"), Optional.empty()),
                new Draft(retract, Optional.empty()),
                new Draft(retract, Optional.empty()))));

        assertEquals(OptionalInt.of(2), e.draft());
        assertEquals(body + " is also stated by draft 1 of this group", e.refusals().getFirst().reason());
        assertEquals(before, engine.lastPosition());
    }

    @Test
    void twoDraftsAboutDifferentStoredThingsAreAccepted() {
        startChecked();
        addTitleProperty();
        String one = checked.assertTuples(checkedNote("one"), Optional.empty()).id() + "/0";
        String two = checked.assertTuples(checkedNote("two"), Optional.empty()).id() + "/0";
        long before = engine.lastPosition();

        List<Receipt> receipts = checked.assertAll(List.of(
                new Draft(title(one, "a"), Optional.empty()),
                new Draft(title(two, "b"), Optional.empty())));

        assertEquals(List.of(before + 1, before + 2), receipts.stream().map(Receipt::position).toList());
    }

    @Test
    void aDraftRefusesANullOccurred() {
        assertThrows(NullPointerException.class, () -> new Draft(note(), null));
    }
}
