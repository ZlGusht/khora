package khora.query.neo4j;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.TreeMap;
import khora.events.AcceptedAction;
import khora.events.Assertion;
import khora.events.Event;
import khora.events.Frontier;
import khora.events.log.InMemoryEventLog;
import khora.query.EventsDatastore;
import khora.query.Operator.Scan;
import khora.query.Query;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A rebuild from a snapshot equals a rebuild from the start of the log (ADR-0XY decision 10). */
class SnapshotTest {
    @TempDir
    Path dir;

    @Test
    void aRebuildFromASnapshotEqualsARebuildFromTheStart() throws IOException {
        var generated = new GeneratedLog(7, 300);
        var store = Neo4jTestServer.empty();
        assertEquals(300, store.catchUp(generated.log));
        var fromStart = store.snapshot();
        var shape = store.shape();

        store.clear();
        store.take(generated.log.read(1, 120), generated.log);
        var file = dir.resolve("at-120.jsonl");
        store.snapshot().write(file);
        store.clear();

        store.rebuild(Snapshot.read(file), generated.log);
        assertEquals(fromStart, store.snapshot());
        assertEquals(shape, store.shape());
        assertEquals(300, store.position());
        var all = Query.of(Scan.statements("t", GeneratedLog.NAME, "n"));
        assertEquals(EquivalenceTest.sorted(new EventsDatastore(generated.log).answer(all)),
                EquivalenceTest.sorted(store.answer(all)));
    }

    @Test
    void aSnapshotIsAtAFrontier() throws IOException {
        var generated = new GeneratedLog(8, 40);
        var store = Neo4jTestServer.empty();
        store.take(generated.log.read(1, 25), generated.log);
        var snapshot = store.snapshot();
        assertEquals(25, snapshot.position());
        assertEquals(Frontier.of(generated.events.subList(0, 25).stream().map(e -> e.id()).toList(), generated.log),
                snapshot.at());
        var file = dir.resolve("s.jsonl");
        snapshot.write(file);
        assertEquals(snapshot, Snapshot.read(file));
        assertFalse(snapshot.rows().isEmpty());
    }

    @Test
    void anEmptyDatastoreHasAnEmptySnapshot() {
        var snapshot = Neo4jTestServer.empty().snapshot();
        assertEquals(new Snapshot(0, new TreeMap<>(), List.of()), snapshot);
        assertEquals(Frontier.empty(), snapshot.at());
    }

    @Test
    void aSnapshotOfAnotherLogIsRefused() {
        var one = new GeneratedLog(9, 10);
        var other = new GeneratedLog(10, 10);
        var store = Neo4jTestServer.empty();
        store.catchUp(one.log);
        var snapshot = store.snapshot();
        assertThrows(IllegalArgumentException.class, () -> store.rebuild(snapshot, other.log));
    }

    @Test
    void aSnapshotOfTheSameEventsInAnotherOrderIsRefused() {
        var a = event(List.of(), 1);
        var b = event(List.of(a), 2);
        var c = event(List.of(a), 3);
        var d = event(List.of(a), 4);
        var abc = new InMemoryEventLog();
        abc.append(List.of(a, b, c));
        var adc = new InMemoryEventLog();
        adc.append(List.of(a, d, c));
        var store = Neo4jTestServer.empty();
        store.catchUp(abc);
        var snapshot = store.snapshot();
        assertThrows(IllegalArgumentException.class, () -> store.rebuild(snapshot, adc));
    }

    @Test
    void aMalformedSnapshotIsRefused() throws IOException {
        var file = dir.resolve("bad.jsonl");
        Files.writeString(file, "{\"heads\":[],\"position\":0,\"type\":\"snapshot\",\"version\":3}\n{\"type\":\"event\"}\n");
        assertThrows(IllegalArgumentException.class, () -> Snapshot.read(file));
        Files.writeString(file, "{\"heads\":[],\"position\":2,\"type\":\"snapshot\",\"version\":3}\n");
        assertThrows(IllegalArgumentException.class, () -> Snapshot.read(file));
        Files.writeString(file, "{\"at\":[],\"position\":0,\"type\":\"snapshot\",\"version\":2}\n");
        assertThrows(IllegalArgumentException.class, () -> Snapshot.read(file));
        Files.writeString(file, "{\"heads\":[],\"position\":0,\"type\":\"snapshot\",\"version\":3}\n");
        assertEquals(new Snapshot(0, new TreeMap<>(), List.of()), Snapshot.read(file));
    }

    private static Event event(List<Event> causes, long recorded) {
        return Event.create(causes.stream().map(Event::id).toList(), recorded, Optional.empty(),
                new AcceptedAction(GeneratedLog.BY, Assertion.action(Assertion.entity())));
    }
}
