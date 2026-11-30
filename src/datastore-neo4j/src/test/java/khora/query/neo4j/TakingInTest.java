package khora.query.neo4j;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import khora.events.AcceptedAction;
import khora.events.Assertion;
import khora.events.Event;
import khora.events.EventId;
import khora.events.Identity;
import khora.events.log.EventLog;
import khora.events.log.Following;
import khora.events.log.Logged;
import khora.query.EventsDatastore;
import khora.query.Operator.Scan;
import khora.query.Query;
import org.junit.jupiter.api.Test;

/** How the datastore takes events in: from where it stopped, never twice, and as they arrive. */
class TakingInTest {

    @Test
    void catchingUpTakesInOnlyWhatIsNew() {
        var generated = new GeneratedLog(11, 30);
        var store = Neo4jTestServer.empty();
        assertEquals(30, store.catchUp(generated.log));
        assertEquals(0, store.catchUp(generated.log));
        assertEquals(0, store.take(generated.log.read(5, 10), generated.log));
        assertEquals(30, store.position());
        assertEquals(new EventsDatastore(generated.log).answer(Query.of(Scan.things("t"))).at(), store.at());
    }

    @Test
    void aGapIsRefused() {
        var generated = new GeneratedLog(12, 10);
        var store = Neo4jTestServer.empty();
        store.take(generated.log.read(1, 3), generated.log);
        assertThrows(IllegalStateException.class, () -> store.take(generated.log.read(5, 1), generated.log));
        assertEquals(3, store.position());
    }

    @Test
    void catchingUpWithAnotherLogIsRefused() {
        var one = new GeneratedLog(14, 10);
        var other = new GeneratedLog(15, 12);
        var store = Neo4jTestServer.empty();
        store.catchUp(one.log);
        assertThrows(IllegalArgumentException.class, () -> store.catchUp(other.log));
        assertThrows(IllegalArgumentException.class, () -> store.follow(other.log));
        assertEquals(10, store.position());
    }

    @Test
    void aClearCutShortIsRefusedUntilClearedAgain() {
        var generated = new GeneratedLog(16, 10);
        var store = Neo4jTestServer.empty();
        store.catchUp(generated.log);
        try (var session = Neo4jTestServer.driver().session()) {
            session.run("MATCH (p:Progress) DELETE p").consume();
        }
        assertThrows(IllegalStateException.class, () -> store.catchUp(generated.log));
        assertThrows(IllegalStateException.class, () -> store.answer(Query.of(Scan.things("t"))));
        store.clear();
        assertEquals(10, store.catchUp(generated.log));
    }

    @Test
    void followingTakesInNewEvents() throws InterruptedException {
        var generated = new GeneratedLog(13, 5);
        var store = Neo4jTestServer.empty();
        var following = store.follow(generated.log);
        try {
            assertEquals(5, store.position());
            generated.log.append(List.of(next(generated.events.get(4).id(), 2000)));
            awaitPosition(store, 6);
            assertEquals(new EventsDatastore(generated.log).answer(Query.of(Scan.things("t"))).at(), store.at());
            assertEquals(EquivalenceTest.sorted(new EventsDatastore(generated.log).answer(Query.of(Scan.things("t")))),
                    EquivalenceTest.sorted(store.answer(Query.of(Scan.things("t")))));
        } finally {
            following.close();
        }
    }

    @Test
    void anEventMissedWhileFollowingIsTakenInWithTheNext() throws InterruptedException {
        var generated = new GeneratedLog(17, 5);
        var dropping = new DroppingLog(generated.log, 6);
        var store = Neo4jTestServer.empty();
        var following = store.follow(dropping);
        try {
            var sixth = next(generated.events.get(4).id(), 2000);
            generated.log.append(List.of(sixth));
            generated.log.append(List.of(next(sixth.id(), 2001)));
            awaitPosition(store, 7);
            assertEquals(7, store.position());
        } finally {
            following.close();
        }
    }

    private static Event next(EventId cause, long recorded) {
        return Event.create(List.of(cause), recorded, Optional.empty(),
                new AcceptedAction(GeneratedLog.BY, Assertion.action(Assertion.entity())));
    }

    private static void awaitPosition(Neo4jDatastore store, long position) throws InterruptedException {
        for (int i = 0; i < 200 && store.position() < position; i++) {
            Thread.sleep(25);
        }
    }

    /** A log whose followers never hear of the event at one position, as if taking it in failed. */
    private record DroppingLog(EventLog log, long dropped) implements EventLog {
        @Override
        public List<Long> append(List<Event> events) {
            return log.append(events);
        }

        @Override
        public List<Logged> read(long from, int max) {
            return log.read(from, max);
        }

        @Override
        public Optional<Event> get(EventId id) {
            return log.get(id);
        }

        @Override
        public List<Event> about(Identity thing) {
            return log.about(thing);
        }

        @Override
        public Following follow(long from, Consumer<Logged> handler) {
            return log.follow(from, logged -> {
                if (logged.position() != dropped) {
                    handler.accept(logged);
                }
            });
        }

        @Override
        public void close() {
            log.close();
        }
    }
}
