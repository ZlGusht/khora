package khora.query.neo4j;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Supplier;
import khora.events.AcceptedAction;
import khora.events.Assertion;
import khora.events.Assertion.Literal;
import khora.events.Assertion.Ref;
import khora.events.Assertion.Value;
import khora.events.Basic;
import khora.events.Event;
import khora.events.EventId;
import khora.events.EventSource;
import khora.events.Frontier;
import khora.events.Identity;
import khora.events.json.Json;
import khora.events.log.EventLog;
import khora.events.log.Following;
import khora.events.log.Logged;
import khora.query.Answer;
import khora.query.Datastore;
import khora.query.Query;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.neo4j.driver.Session;
import org.neo4j.driver.SessionConfig;
import org.neo4j.driver.TransactionContext;
import org.neo4j.driver.exceptions.Neo4jException;

/**
 * The graph datastore, on Neo4j: the entities, attributes and relationships that the log's
 * events assert, as they stand now ([[The graph datastore materializes entities, not events]]).
 *
 * <p>Each thing is a {@code Thing} node with its identity as {@code id}. A thing that was brought
 * into being, {@code (,,)}, is also an {@code Entity}. Each statement {@code (thing, attribute,
 * value)} is a relationship from the thing, typed by the attribute's identity as it is, holding the
 * statement's identity as {@code statement}. It ends at the thing a reference names, or at a
 * {@code Value} node that holds a literal as {@code kind} (0 an integer, 1 a string) and
 * {@code value}. A retraction is a statement too, and deletes what its target asserted: the entity
 * label, or the target's relationship and value node. The target is read from its event. Events are
 * not stored; a {@code Progress} node holds the last log position taken in and the frontier of
 * everything taken in, as its heads with their positions.
 *
 * <p>It answers only at that frontier, each query as one Cypher query ({@link CypherQuery}). An
 * answer or a snapshot never sees a page half taken in: this instance's reads wait for its writes.
 * The datastore owns its database: {@link #clear()} deletes everything with these labels, and no
 * other writer is expected.
 */
public final class Neo4jDatastore implements Datastore, AutoCloseable {
    static final int PAGE = 1000;

    private static final List<String> SCHEMA = List.of(
            "CREATE CONSTRAINT khora_thing IF NOT EXISTS FOR (t:Thing) REQUIRE t.id IS UNIQUE",
            "CREATE CONSTRAINT khora_progress IF NOT EXISTS FOR (p:Progress) REQUIRE p.key IS UNIQUE");

    private final Driver driver;
    private final boolean ownsDriver;
    private final SessionConfig config;
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();

    /**
     * A datastore in the database {@code neo4j} of the server at {@code uri}, which it closes with
     * itself.
     */
    public static Neo4jDatastore open(String uri, String user, String password) {
        var driver = GraphDatabase.driver(uri, AuthTokens.basic(user, password));
        try {
            driver.verifyConnectivity();
            return new Neo4jDatastore(driver, "neo4j", true);
        } catch (RuntimeException e) {
            driver.close();
            throw e;
        }
    }

    /** A datastore in {@code database}, through {@code driver}, which the caller keeps and closes. */
    public Neo4jDatastore(Driver driver, String database) {
        this(driver, database, false);
    }

    private Neo4jDatastore(Driver driver, String database, boolean ownsDriver) {
        this.driver = Objects.requireNonNull(driver, "driver");
        this.config = SessionConfig.forDatabase(Objects.requireNonNull(database, "database"));
        this.ownsDriver = ownsDriver;
        try (var session = session()) {
            for (var statement : SCHEMA) {
                session.executeWriteWithoutResult(tx -> tx.run(statement).consume());
            }
        }
    }

    private Session session() {
        return driver.session(config);
    }

    private <T> T reading(Supplier<T> read) {
        lock.readLock().lock();
        try {
            return read.get();
        } finally {
            lock.readLock().unlock();
        }
    }

    private <T> T writing(Supplier<T> write) {
        lock.writeLock().lock();
        try {
            return write.get();
        } finally {
            lock.writeLock().unlock();
        }
    }

    // Progress

    /**
     * The last log position taken in, and the heads of everything taken in with their positions.
     * The event at {@code position} is one of the heads.
     */
    record Progress(long position, SortedMap<EventId, Long> heads) {
        static final Progress NONE = new Progress(0, new TreeMap<>());

        Progress {
            heads = new TreeMap<>(heads);
            if ((position == 0) != heads.isEmpty()) {
                throw new IllegalArgumentException("a position has heads exactly when it is not 0");
            }
            if (!heads.isEmpty() && heads.values().stream().max(Long::compare).orElseThrow() != position) {
                throw new IllegalArgumentException("the last head is at position " + position);
            }
        }

        Frontier at() {
            return new Frontier(new TreeSet<>(heads.keySet()));
        }

        /**
         * Refuses {@code log} unless its first {@code position} events are the ones taken in: each
         * head is in the log at its position. Those events are then causes of the heads, so they
         * are the heads' past, which is exactly what was taken in.
         */
        void check(EventLog log) {
            for (var head : heads.entrySet()) {
                var at = log.read(head.getValue(), 1);
                if (at.isEmpty() || !at.get(0).event().id().equals(head.getKey())) {
                    throw new IllegalArgumentException("the log does not hold " + head.getKey().value()
                            + " at position " + head.getValue() + ": it is not the log taken in");
                }
            }
        }
    }

    private static Progress progress(TransactionContext tx) {
        var records = tx.run("MATCH (p:Progress {key: 'khora'}) RETURN p.position AS position, p.heads AS heads, "
                + "p.positions AS positions").list();
        if (records.isEmpty()) {
            if (!tx.run("MATCH (n) WHERE n:Thing OR n:Value RETURN 1 LIMIT 1").list().isEmpty()) {
                throw new IllegalStateException("the datastore holds things but no progress: a clear was cut short;"
                        + " clear it again");
            }
            return Progress.NONE;
        }
        var r = records.get(0);
        var ids = r.get("heads").asList(v -> new EventId(v.asString()));
        var positions = r.get("positions").asList(v -> v.asLong());
        var heads = new TreeMap<EventId, Long>();
        for (int i = 0; i < ids.size(); i++) {
            heads.put(ids.get(i), positions.get(i));
        }
        return new Progress(r.get("position").asLong(), heads);
    }

    private static void setProgress(TransactionContext tx, Progress p) {
        tx.run("MERGE (p:Progress {key: 'khora'}) SET p.position = $position, p.heads = $heads, p.positions = $positions",
                Map.of("position", p.position(), "heads", p.heads().keySet().stream().map(EventId::value).toList(),
                        "positions", List.copyOf(p.heads().values()))).consume();
    }

    private Progress progress() {
        try (var session = session()) {
            return session.executeRead(Neo4jDatastore::progress);
        }
    }

    /** The last log position taken in; 0 before any. */
    public long position() {
        return progress().position();
    }

    /** The frontier of every event taken in: the one frontier the datastore answers at. */
    public Frontier at() {
        return progress().at();
    }

    // Taking events in

    /**
     * Takes in the events of {@code log} after the last position taken in, a page per transaction,
     * and returns how many it took in.
     *
     * @throws IllegalArgumentException if {@code log} is not the log the datastore took its events from
     */
    public long catchUp(EventLog log) {
        progress().check(log);
        return takeNew(log);
    }

    private long takeNew(EventLog log) {
        long taken = 0;
        while (true) {
            var page = log.read(position() + 1, PAGE);
            if (page.isEmpty()) {
                return taken;
            }
            taken += take(page, log);
        }
    }

    /**
     * Catches up with {@code log}, then takes in what the log appends, until the returned
     * {@link Following} is closed. Each new event is a signal to catch up, so an event that failed
     * to be taken in is taken in with the next one.
     *
     * @throws IllegalArgumentException if {@code log} is not the log the datastore took its events from
     */
    public Following follow(EventLog log) {
        catchUp(log);
        return log.follow(position() + 1, logged -> takeNew(log));
    }

    /**
     * Takes in {@code page} in one transaction and returns how many events it took in. Events at or
     * before the last position taken in are skipped. A retraction's target is looked up in the page,
     * then in {@code source}.
     *
     * @throws IllegalStateException if the page skips a position
     */
    long take(List<Logged> page, EventSource source) {
        var inPage = new HashMap<EventId, Event>();
        page.forEach(l -> inPage.put(l.event().id(), l.event()));
        EventSource lookup = id -> Optional.ofNullable(inPage.get(id)).or(() -> source.get(id));
        return writing(() -> {
            try (var session = session()) {
                return session.executeWrite(tx -> {
                    var progress = progress(tx);
                    long next = progress.position() + 1;
                    var heads = new TreeMap<>(progress.heads());
                    var writes = new Writes(tx);
                    for (var logged : page) {
                        if (logged.position() < next) {
                            continue;
                        }
                        if (logged.position() > next) {
                            throw new IllegalStateException("expected log position " + next + ", got " + logged.position());
                        }
                        writes.event(logged.event(), lookup);
                        logged.event().causes().forEach(heads::remove);
                        heads.put(logged.event().id(), logged.position());
                        next++;
                    }
                    writes.flush();
                    if (next - 1 > progress.position()) {
                        setProgress(tx, new Progress(next - 1, heads));
                    }
                    return next - 1 - progress.position();
                });
            }
        });
    }

    /**
     * The writes of a page, in order. Statements are gathered and written together; a retraction
     * first writes what was gathered, so it deletes what came before it.
     */
    private static final class Writes {
        private final TransactionContext tx;
        private final List<String> entities = new ArrayList<>();
        private final List<Map<String, Object>> statements = new ArrayList<>();

        Writes(TransactionContext tx) {
            this.tx = tx;
        }

        /**
         * Writes what {@code event} asserts. A tuple that a retraction in the same event targets is
         * not written, though a retraction can come before its target in an event; a retraction it
         * targets still deletes what its own target asserted.
         */
        void event(Event event, EventSource lookup) {
            if (!(event.body() instanceof AcceptedAction accepted)) {
                return;
            }
            var tuples = Assertion.in(accepted.action()).orElse(List.of()).stream().map(t -> t.in(event.id())).toList();
            var retractedHere = new HashSet<Identity>();
            for (var tuple : tuples) {
                if (retraction(tuple)) {
                    tuple.identity().filter(t -> t.event().equals(Optional.of(event.id()))).ifPresent(retractedHere::add);
                }
            }
            for (int i = 0; i < tuples.size(); i++) {
                var tuple = tuples.get(i);
                var id = Identity.of(event.id(), i);
                if (retraction(tuple) && !tuple.identity().get().event().equals(Optional.of(event.id()))) {
                    retract(tuple.identity().get(), lookup);
                }
                if (retractedHere.contains(id)) {
                    continue;
                }
                if (tuple.equals(Assertion.entity())) {
                    entities.add(id.value());
                } else if (tuple.identity().isPresent() && tuple.attribute().isPresent() && tuple.value().isPresent()) {
                    statements.add(statement(id.value(), tuple.identity().get().value(),
                            tuple.attribute().get().value(), tuple.value().get()));
                }
            }
        }

        private static boolean retraction(Assertion tuple) {
            return tuple.identity().isPresent() && tuple.attribute().filter(Basic.RETRACTED::equals).isPresent();
        }

        /**
         * Deletes what the statement {@code target} asserted. A target that is not a statement of an
         * event in {@code lookup}, or that asserted nothing the datastore keeps, deletes nothing.
         */
        private void retract(Identity target, EventSource lookup) {
            var asserted = target.event().flatMap(lookup::get).flatMap(e -> tupleAt(e, target));
            if (asserted.isEmpty()) {
                return;
            }
            flush();
            var tuple = asserted.get();
            if (tuple.equals(Assertion.entity())) {
                tx.run("MATCH (t:Thing {id: $id}) REMOVE t:Entity", Map.of("id", target.value())).consume();
            } else if (tuple.identity().isPresent() && tuple.attribute().isPresent() && tuple.value().isPresent()) {
                tx.run("""
                        MATCH (:Thing {id: $thing})-[r:$($attribute) {statement: $statement}]->(o)
                        DELETE r
                        WITH o WHERE o:Value
                        DELETE o""", Map.of("thing", tuple.identity().get().value(),
                        "attribute", tuple.attribute().get().value(), "statement", target.value())).consume();
            }
        }

        private static Optional<Assertion> tupleAt(Event event, Identity target) {
            if (!(event.body() instanceof AcceptedAction accepted)) {
                return Optional.empty();
            }
            int index = Integer.parseInt(target.value().substring(target.value().indexOf('/') + 1));
            var tuples = Assertion.in(accepted.action()).orElse(List.of());
            return index < tuples.size() ? Optional.of(tuples.get(index).in(event.id())) : Optional.empty();
        }

        /** Writes the gathered entities and statements. */
        void flush() {
            if (!entities.isEmpty()) {
                tx.run("UNWIND $ids AS id MERGE (t:Thing {id: id}) SET t:Entity", Map.of("ids", List.copyOf(entities)))
                        .consume();
                entities.clear();
            }
            if (!statements.isEmpty()) {
                write(tx, statements);
                statements.clear();
            }
        }
    }

    /** A statement as {@link #write} takes it. */
    private static Map<String, Object> statement(String statement, String thing, String attribute, Value value) {
        var row = new HashMap<String, Object>();
        row.put("statement", statement);
        row.put("thing", thing);
        row.put("attribute", attribute);
        switch (value) {
            case Ref r -> row.put("target", r.id().value());
            case Literal l -> {
                var pair = CypherQuery.pair(l);
                row.put("kind", pair.get(0));
                row.put("value", pair.get(1));
            }
        }
        return row;
    }

    /** Writes {@code statements}: each a relationship to the thing it names, or to a new value node. */
    private static void write(TransactionContext tx, List<Map<String, Object>> statements) {
        var refs = statements.stream().filter(s -> s.containsKey("target")).toList();
        var literals = statements.stream().filter(s -> !s.containsKey("target")).toList();
        if (!refs.isEmpty()) {
            tx.run("""
                    UNWIND $rows AS r
                    MERGE (t:Thing {id: r.thing})
                    MERGE (o:Thing {id: r.target})
                    CREATE (t)-[:$(r.attribute) {statement: r.statement}]->(o)""", Map.of("rows", refs)).consume();
        }
        if (!literals.isEmpty()) {
            tx.run("""
                    UNWIND $rows AS r
                    MERGE (t:Thing {id: r.thing})
                    CREATE (t)-[:$(r.attribute) {statement: r.statement}]->(:Value {kind: r.kind, value: r.value})""",
                    Map.of("rows", literals)).consume();
        }
    }

    /**
     * Deletes everything the datastore holds, the progress first: a clear cut short leaves things
     * without progress, which the datastore refuses until it is cleared.
     */
    public void clear() {
        writing(() -> {
            try (var session = session()) {
                session.executeWriteWithoutResult(tx -> tx.run("MATCH (p:Progress) DELETE p").consume());
                session.run("""
                        MATCH (n) WHERE n:Thing OR n:Value
                        CALL (n) { DETACH DELETE n } IN TRANSACTIONS OF 10000 ROWS""").consume();
            }
            return null;
        });
    }

    // Snapshots

    /** What the datastore holds now. */
    public Snapshot snapshot() {
        return reading(() -> {
            try (var session = session()) {
                return session.executeRead(tx -> {
                    var progress = progress(tx);
                    var rows = new ArrayList<String>();
                    tx.run("MATCH (t:Thing) RETURN t.id AS id, t:Entity AS entity ORDER BY id").forEachRemaining(r ->
                            rows.add(Json.Obj.of(Map.of(
                                    "type", new Json.Str(r.get("entity").asBoolean() ? "entity" : "thing"),
                                    "id", new Json.Str(r.get("id").asString()))).canonical()));
                    tx.run("MATCH (t:Thing)-[r]->(o) RETURN r.statement AS statement, t.id AS thing, "
                            + "type(r) AS attribute, " + "CASE WHEN o:Value THEN [o.kind, o.value] ELSE [2, o.id] END"
                            + " AS value ORDER BY statement").forEachRemaining(r -> rows.add(Json.Obj.of(Map.of(
                                    "type", new Json.Str("statement"),
                                    "statement", new Json.Str(r.get("statement").asString()),
                                    "thing", new Json.Str(r.get("thing").asString()),
                                    "attribute", new Json.Str(r.get("attribute").asString()),
                                    "value", Assertion.valueJson(CypherQuery.value(r.get("value").asList()))))
                            .canonical()));
                    return new Snapshot(progress.position(), progress.heads(), rows);
                });
            }
        });
    }

    /** Replaces everything the datastore holds with {@code snapshot}. */
    public void restore(Snapshot snapshot) {
        var things = new ArrayList<Map<String, Object>>();
        var statements = new ArrayList<Map<String, Object>>();
        for (var row : snapshot.parsed()) {
            switch (row.str("type")) {
                case "entity", "thing" -> things.add(Map.of("id", row.str("id"), "entity", row.str("type").equals("entity")));
                case "statement" -> statements.add(statement(row.str("statement"), row.str("thing"), row.str("attribute"),
                        Assertion.valueOf(row.obj("value"))));
                default -> throw new IllegalArgumentException("unknown row type " + row.str("type"));
            }
        }
        writing(() -> {
            clear();
            try (var session = session()) {
                session.executeWriteWithoutResult(tx -> {
                    tx.run("""
                            UNWIND $rows AS r
                            CREATE (t:Thing {id: r.id})
                            WITH t, r WHERE r.entity
                            SET t:Entity""", Map.of("rows", things)).consume();
                    write(tx, statements);
                    setProgress(tx, new Progress(snapshot.position(), snapshot.heads()));
                });
            }
            return null;
        });
    }

    /**
     * Restores {@code snapshot}, then catches up with {@code log}.
     *
     * @throws IllegalArgumentException if the snapshot is not of {@code log}: a head of the snapshot
     *     is not in the log at its position
     */
    public void rebuild(Snapshot snapshot, EventLog log) {
        new Progress(snapshot.position(), snapshot.heads()).check(log);
        writing(() -> {
            restore(snapshot);
            return takeNew(log);
        });
    }

    /** The number of nodes per label and of relationships, for tests. */
    Map<String, Long> shape() {
        try (var session = session()) {
            return session.executeRead(tx -> {
                var shape = new TreeMap<String, Long>();
                tx.run("MATCH (n) UNWIND labels(n) AS label RETURN label, count(*) AS n").forEachRemaining(
                        r -> shape.put(r.get("label").asString(), r.get("n").asLong()));
                tx.run("MATCH ()-[r]->() RETURN count(r) AS n").forEachRemaining(r -> shape.put("relationships",
                        r.get("n").asLong()));
                return shape;
            });
        }
    }

    // Answering

    /**
     * {@inheritDoc}
     *
     * @throws IllegalArgumentException if the query names a frontier other than everything taken in
     */
    @Override
    public Answer answer(Query query) {
        var cypher = CypherQuery.of(query);
        return reading(() -> {
            try (var session = session()) {
                return session.executeRead(tx -> {
                    var at = progress(tx).at();
                    if (query.at().isPresent() && !query.at().get().heads().equals(at.heads())) {
                        throw new IllegalArgumentException("the graph datastore answers only at everything it has taken in");
                    }
                    var rows = new ArrayList<List<Value>>();
                    tx.run(cypher.text(), cypher.parameters()).forEachRemaining(r -> {
                        var row = new ArrayList<Value>();
                        query.returns().forEach(c -> row.add(CypherQuery.value(r.get(cypher.variable(c)).asList())));
                        rows.add(row);
                    });
                    return new Answer(at, query.returns(), rows);
                });
            } catch (Neo4jException e) {
                if (e.gqlStatus().equals("22003") || e.gqlStatus().equals("22N28")) {
                    throw new ArithmeticException("a sum leaves the range of a 64-bit integer");
                }
                throw e;
            }
        });
    }

    @Override
    public void close() {
        if (ownsDriver) {
            driver.close();
        }
    }
}
