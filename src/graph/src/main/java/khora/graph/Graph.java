package khora.graph;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import khora.event.Action.Assert;
import khora.event.Event;
import khora.event.Identity;
import khora.event.Identity.Id;
import khora.event.Identity.Temp;
import khora.event.Query;
import khora.event.Query.ByKind;
import khora.event.Query.RelatedTo;
import khora.event.Result;
import khora.event.Result.Thing;
import khora.event.Tuple;
import khora.event.Value;
import khora.event.Value.InstantValue;
import khora.event.Value.Ref;
import khora.event.Value.Text;

/**
 * An in-memory graph of things and statements, built from asserts. It knows no domain words: only
 * {@code kind}, which it indexes, and {@code retracted}, which hides a statement.
 *
 * <p>In an assert with id {@code E}, the tuple at 0-based index {@code n} gets the id {@code E/n}: a
 * tuple with empty attribute and value creates the thing named by its {@code Temp} identity, every
 * other tuple is a statement. Temp names, as identities or in refs, resolve within that one assert.
 */
public final class Graph {

    static final String KIND = "kind";
    static final String RETRACTED = "retracted";

    /** One statement: thing {@code subject} has {@code value} under {@code attribute}. Refs hold an {@code Id}. */
    private record Statement(String id, String subject, String attribute, Value value) {}

    /** Thing id to the ids of its statements, in the order they were asserted. */
    private final Map<String, List<String>> things = new LinkedHashMap<>();

    private final Map<String, Statement> statements = new HashMap<>();
    private final Set<String> retracted = new HashSet<>();

    /** Kind to the ids of the non-retracted {@code kind} statements naming it, in assert order. */
    private final Map<String, Set<String>> byKind = new HashMap<>();

    /**
     * Adds the assert's things and statements, and applies its retractions. Checks the whole assert
     * before changing anything, so a refused assert leaves the graph as it was: it has no effect.
     *
     * @throws IllegalArgumentException if the event is not an assert, or a tuple names an unknown
     *     temp name, thing or statement, or has only one of attribute and value
     */
    public void apply(Event assertEvent) {
        if (!(assertEvent.body().action() instanceof Assert a)) {
            throw new IllegalArgumentException("not an assert: " + assertEvent.id());
        }
        String prefix = assertEvent.id() + "/";
        List<Tuple> tuples = a.tuples();

        Map<String, String> temps = new HashMap<>();
        List<String> created = new ArrayList<>();
        for (int n = 0; n < tuples.size(); n++) {
            Tuple t = tuples.get(n);
            if (t.attribute().isEmpty() && t.value().isEmpty()) {
                if (!(t.identity() instanceof Temp temp)) {
                    throw new IllegalArgumentException("a create tuple needs a temp name: " + t);
                }
                if (temps.putIfAbsent(temp.name(), prefix + n) != null) {
                    throw new IllegalArgumentException("temp name created twice: " + temp.name());
                }
                created.add(prefix + n);
            }
        }

        List<Statement> added = new ArrayList<>();
        Set<String> retracting = new LinkedHashSet<>();
        for (int n = 0; n < tuples.size(); n++) {
            Tuple t = tuples.get(n);
            if (t.attribute().isEmpty() && t.value().isEmpty()) {
                continue;
            }
            if (t.attribute().isEmpty() || t.value().isEmpty()) {
                throw new IllegalArgumentException("a statement needs both attribute and value: " + t);
            }
            String attribute = t.attribute().get();
            if (attribute.equals(RETRACTED)) {
                if (!(t.identity() instanceof Id id) || !statements.containsKey(id.value())) {
                    throw new IllegalArgumentException("retracted must name a stored statement: " + t);
                }
                retracting.add(id.value());
                continue;
            }
            String subject = thingId(t.identity(), temps, created);
            Value value = t.value().get() instanceof Ref r
                    ? new Ref(new Id(thingId(r.target(), temps, created)))
                    : t.value().get();
            added.add(new Statement(prefix + n, subject, attribute, value));
        }

        created.forEach(id -> things.put(id, new ArrayList<>()));
        for (Statement s : added) {
            statements.put(s.id(), s);
            things.get(s.subject()).add(s.id());
            if (s.attribute().equals(KIND) && s.value() instanceof Text kind) {
                byKind.computeIfAbsent(kind.v(), k -> new LinkedHashSet<>()).add(s.id());
            }
        }
        for (String id : retracting) {
            retracted.add(id);
            Statement s = statements.get(id);
            if (s.attribute().equals(KIND) && s.value() instanceof Text kind) {
                byKind.getOrDefault(kind.v(), Set.of()).remove(id);
            }
        }
    }

    /** Whether a thing with this id was created. */
    public boolean hasThing(String id) {
        return things.containsKey(id);
    }

    /** Whether a statement with this id is stored, retracted or not. */
    public boolean hasStatement(String id) {
        return statements.containsKey(id);
    }

    /** The things the query matches, each with its non-retracted attributes and its refs expanded one level. */
    public Result query(Query q) {
        Set<String> ids = switch (q) {
            case ByKind b -> byKind(b);
            case RelatedTo r -> relatedTo(r);
        };
        return new Result(ids.stream().map(id -> thing(id, true)).toList());
    }

    private Set<String> byKind(ByKind q) {
        Set<String> ids = new LinkedHashSet<>();
        for (String statementId : byKind.getOrDefault(q.kind(), Set.of())) {
            String thing = statements.get(statementId).subject();
            if (q.timeAttribute().isEmpty() || inRange(thing, q.timeAttribute().get(), q.from(), q.to())) {
                ids.add(thing);
            }
        }
        return ids;
    }

    /** Whether the thing has an instant under the attribute in {@code [from, to)}; an empty bound is open. */
    private boolean inRange(String thing, String attribute, Optional<Instant> from, Optional<Instant> to) {
        return live(thing, attribute).stream().anyMatch(v -> v instanceof InstantValue(Instant at)
                && from.map(f -> !at.isBefore(f)).orElse(true)
                && to.map(at::isBefore).orElse(true));
    }

    private Set<String> relatedTo(RelatedTo q) {
        Set<String> ids = new LinkedHashSet<>();
        if (things.containsKey(q.thingId())) {
            for (Value v : live(q.thingId(), q.attribute())) {
                if (v instanceof Ref(Id(String target)) && things.containsKey(target)) {
                    ids.add(target);
                }
            }
        }
        return ids;
    }

    /** The non-retracted values the thing has under the attribute. */
    private List<Value> live(String thing, String attribute) {
        return liveStatements(thing).stream()
                .filter(s -> s.attribute().equals(attribute))
                .map(Statement::value)
                .toList();
    }

    private List<Statement> liveStatements(String thing) {
        return things.get(thing).stream()
                .filter(id -> !retracted.contains(id))
                .map(statements::get)
                .toList();
    }

    private Thing thing(String id, boolean expand) {
        Map<String, List<Value>> attributes = new LinkedHashMap<>();
        Map<String, Thing> expanded = new LinkedHashMap<>();
        for (Statement s : liveStatements(id)) {
            attributes.computeIfAbsent(s.attribute(), a -> new ArrayList<>()).add(s.value());
            if (expand && s.value() instanceof Ref(Id(String target)) && things.containsKey(target)) {
                expanded.computeIfAbsent(target, t -> thing(t, false));
            }
        }
        Map<String, List<Value>> frozen = new LinkedHashMap<>();
        attributes.forEach((a, values) -> frozen.put(a, List.copyOf(values)));
        return new Thing(id, frozen, expanded);
    }

    /** The stored thing id an identity names: a temp created in this assert, or an existing thing. */
    private String thingId(Identity identity, Map<String, String> temps, List<String> created) {
        String id = switch (identity) {
            case Temp t -> {
                String resolved = temps.get(t.name());
                if (resolved == null) {
                    throw new IllegalArgumentException("unknown temp name: " + t.name());
                }
                yield resolved;
            }
            case Id i -> i.value();
        };
        if (!things.containsKey(id) && !created.contains(id)) {
            throw new IllegalArgumentException("unknown thing: " + id);
        }
        return id;
    }
}
