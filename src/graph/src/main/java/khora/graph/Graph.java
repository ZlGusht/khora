package khora.graph;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import khora.event.Action.Answer;
import khora.event.Action.Assert;
import khora.event.Event;
import khora.event.Identity;
import khora.event.Identity.Id;
import khora.event.Identity.Temp;
import khora.event.Query;
import khora.event.Query.ByType;
import khora.event.Query.RelatedTo;
import khora.event.Result;
import khora.event.Statement;
import khora.event.Statements;
import khora.event.Tuple;
import khora.event.Value;
import khora.event.Value.InstantValue;
import khora.event.Value.Ref;
import khora.event.Value.Text;
import khora.ontology.Checker;
import khora.ontology.Core;
import khora.ontology.OntologyView;
import khora.ontology.StatementRef;

/**
 * An in-memory graph of things and statements, built from asserts. It knows no domain words, only
 * the core words: {@code type}, {@code subClassOf} and {@code member_of} answer queries, the core
 * words answer the {@link OntologyView}, and {@code retracted} hides a statement. A retracted
 * statement counts nowhere: not in queries, the view, or the expansion.
 *
 * <p>In an assert with id {@code E}, the tuple at 0-based index {@code n} gets the id {@code E/n}: a
 * tuple with empty attribute and value creates the thing named by its {@code Temp} identity, every
 * other tuple is a statement. Temp names, as identities or in refs, resolve within that one assert.
 */
public final class Graph implements OntologyView, Statements {

    static final String RETRACTED = Checker.RETRACTED;

    /** Thing id to the ids of its statements, in the order they were asserted. */
    private final Map<String, List<String>> things = new LinkedHashMap<>();

    private final Map<String, Statement> statements = new HashMap<>();
    private final Set<String> retracted = new HashSet<>();

    /**
     * A class id, as a {@code type} value names it (the class need not exist yet), to the ids of
     * the non-retracted {@code type} statements naming it, in assert order.
     */
    private final Map<String, Set<String>> typesByClass = new HashMap<>();

    /** The apply sequence of each indexed {@code type} statement, so a merge keeps assert order. */
    private final Map<String, Long> typeSequence = new HashMap<>();

    private long nextTypeSequence;

    /**
     * A class id to the ids of the non-retracted {@code subClassOf} statements whose value refers
     * to it: the reverse of the edges {@link #superClassesOf} follows. A statement's subject is the subclass.
     */
    private final Map<String, Set<String>> subclassStatements = new HashMap<>();

    /** Test seam, not part of the API: the type statements {@code byType} visited since the last reset. */
    private long visited;

    long visited() {
        return visited;
    }

    void resetVisited() {
        visited = 0;
    }

    /** Label text to the ids of the non-retracted {@code label} statements with it, in assert order. */
    private final Map<String, Set<String>> byLabel = new HashMap<>();

    /**
     * Adds the assert's things and statements, and applies its retractions. Checks the whole assert
     * before changing anything, so a refused assert leaves the graph as it was: it has no effect.
     *
     * @throws IllegalArgumentException if a tuple names an unknown temp name, thing or statement, or
     *     has only one of attribute and value
     */
    public void apply(Event assertEvent) {
        Assert a = (Assert) assertEvent.body().action();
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
            if (s.attribute().equals(Core.TYPE) && s.value() instanceof Ref(Id(String cls))) {
                typesByClass.computeIfAbsent(cls, k -> new LinkedHashSet<>()).add(s.id());
                typeSequence.put(s.id(), nextTypeSequence++);
            } else if (s.attribute().equals(Core.SUB_CLASS_OF) && s.value() instanceof Ref(Id(String parent))) {
                subclassStatements.computeIfAbsent(parent, k -> new LinkedHashSet<>()).add(s.id());
            } else if (s.attribute().equals(Core.LABEL) && s.value() instanceof Text(String label)) {
                byLabel.computeIfAbsent(label, k -> new LinkedHashSet<>()).add(s.id());
            }
        }
        for (String id : retracting) {
            retracted.add(id);
            Statement s = statements.get(id);
            if (s.attribute().equals(Core.TYPE) && s.value() instanceof Ref(Id(String cls))) {
                typeSequence.remove(id);
                dropFrom(typesByClass, cls, id);
            } else if (s.attribute().equals(Core.SUB_CLASS_OF) && s.value() instanceof Ref(Id(String parent))) {
                dropFrom(subclassStatements, parent, id);
            }
            if (s.attribute().equals(Core.LABEL) && s.value() instanceof Text(String label)) {
                byLabel.getOrDefault(label, Set.of()).remove(id);
            }
        }
    }

    private static void dropFrom(Map<String, Set<String>> index, String key, String id) {
        Set<String> ids = index.get(key);
        if (ids != null) {
            ids.remove(id);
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

    /**
     * The things the query matches, each with its non-retracted attributes and its refs expanded one
     * level: the result a reader rebuilds from {@link #answer}, built the same way.
     */
    public Result query(Query q) {
        return Result.of(answer(q, 0), this);
    }

    /**
     * The answer to the query, as ids: the matched things in match order, then each matched thing's
     * non-retracted statements in assert order, then those of each ref target not listed yet. Each
     * statement is listed once.
     *
     * @param position the log position the graph has applied, which the answer records
     */
    public Answer answer(Query q, long position) {
        Set<String> ids = switch (q) {
            case ByType b -> byType(b);
            case RelatedTo r -> relatedTo(r);
        };
        Set<String> listed = new LinkedHashSet<>();
        Set<String> targets = new LinkedHashSet<>();
        for (String id : ids) {
            for (Statement s : liveStatements(id)) {
                listed.add(s.id());
                if (s.value() instanceof Ref(Id(String target))) {
                    targets.add(target);
                }
            }
        }
        for (String target : targets) {
            liveStatements(target).forEach(s -> listed.add(s.id()));
        }
        return new Answer(position, List.copyOf(ids), List.copyOf(listed));
    }

    /** Any stored statement, retracted or not, so an answer given before a retraction reads back as it was. */
    @Override
    public Optional<Statement> statement(String id) {
        return Optional.ofNullable(statements.get(id));
    }

    /**
     * The things with a live type whose classes include the query's class, in the order of their
     * type statements, then filtered by scope and time range. Only the asked class and the classes
     * below it are visited, through the index.
     */
    private Set<String> byType(ByType q) {
        Ref scope = q.scopeId().map(id -> new Ref(new Id(id))).orElse(null);
        List<String> selected = new ArrayList<>();
        for (String cls : classesAtOrBelow(q.classId())) {
            selected.addAll(typesByClass.getOrDefault(cls, Set.of()));
        }
        visited += selected.size();
        selected.sort(Comparator.comparingLong(typeSequence::get));
        Set<String> ids = new LinkedHashSet<>();
        for (String statementId : selected) {
            String thing = statements.get(statementId).subject();
            if ((scope == null || live(thing, Core.MEMBER_OF).contains(scope))
                    && (q.timeAttribute().isEmpty() || inRange(thing, q.timeAttribute().get(), q.from(), q.to()))) {
                ids.add(thing);
            }
        }
        return ids;
    }

    /** The class and every class below it through live {@code subClassOf}, each once, so a cycle ends. */
    private Set<String> classesAtOrBelow(String classId) {
        Set<String> out = new LinkedHashSet<>();
        Deque<String> todo = new ArrayDeque<>(List.of(classId));
        while (!todo.isEmpty()) {
            String c = todo.pop();
            if (out.add(c)) {
                for (String statementId : subclassStatements.getOrDefault(c, Set.of())) {
                    todo.push(statements.get(statementId).subject());
                }
            }
        }
        return out;
    }

    /** Whether the thing has an instant under the attribute in {@code [from, to)}; an empty bound is open. */
    private boolean inRange(String thing, String attribute, Optional<Instant> from, Optional<Instant> to) {
        return live(thing, attribute).stream().anyMatch(v -> v instanceof InstantValue(Instant at)
                && from.map(f -> !at.isBefore(f)).orElse(true)
                && to.map(at::isBefore).orElse(true));
    }

    private Set<String> relatedTo(RelatedTo q) {
        return refs(q.thingId(), q.attribute());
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

    // ---- names ----

    /**
     * The class whose live {@code label} is {@code label}: a thing with Class among the classes of
     * its types (so a Datatype too).
     *
     * @throws IllegalArgumentException naming every matching id, when more than one class has the label
     */
    public Optional<String> classNamed(String label) {
        return named(label, Core.CLASS, "class");
    }

    @Override
    public List<String> classesNamed(String label) {
        return labelled(label).stream().filter(id -> isA(id, Core.CLASS)).toList();
    }

    /**
     * The scope whose live {@code label} is {@code label}.
     *
     * @throws IllegalArgumentException naming every matching id, when more than one scope has the label
     */
    public Optional<String> scopeNamed(String label) {
        return named(label, Core.SCOPE, "scope");
    }

    private Optional<String> named(String label, String cls, String what) {
        List<String> found = labelled(label).stream().filter(id -> isA(id, cls)).toList();
        if (found.size() > 1) {
            throw new IllegalArgumentException("ambiguous " + what + " label " + label + ": " + String.join(", ", found));
        }
        return found.stream().findFirst();
    }

    /** The things with a live {@code label} equal to {@code label}, each once, in assert order. */
    private List<String> labelled(String label) {
        Set<String> ids = new LinkedHashSet<>();
        for (String statementId : byLabel.getOrDefault(label, Set.of())) {
            ids.add(statements.get(statementId).subject());
        }
        return List.copyOf(ids);
    }

    /** Whether {@code cls} is among the classes of the thing's live types. */
    private boolean isA(String thing, String cls) {
        return typesOf(thing).stream().anyMatch(t -> superClassesOf(t).contains(cls));
    }

    // ---- OntologyView ----

    @Override
    public Set<String> typesOf(String thingId) {
        return refs(thingId, Core.TYPE);
    }

    @Override
    public Set<String> superClassesOf(String classId) {
        Set<String> out = new LinkedHashSet<>();
        Deque<String> todo = new ArrayDeque<>(List.of(classId));
        while (!todo.isEmpty()) {
            String c = todo.pop();
            if (out.add(c)) {
                todo.addAll(refs(c, Core.SUB_CLASS_OF));
            }
        }
        return out;
    }

    @Override
    public List<String> propertiesNamed(String label) {
        return labelled(label).stream().filter(id -> isA(id, Core.PROPERTY)).toList();
    }

    @Override
    public Optional<String> domainOf(String propertyId) {
        return refs(propertyId, Core.DOMAIN).stream().findFirst();
    }

    @Override
    public Optional<String> rangeOf(String propertyId) {
        return refs(propertyId, Core.RANGE).stream().findFirst();
    }

    @Override
    public Optional<Integer> maxCountOf(String propertyId) {
        return liveOrNone(propertyId, Core.MAX_COUNT).stream()
                .filter(v -> v instanceof Value.Number)
                .map(v -> ((Value.Number) v).v().intValue())
                .findFirst();
    }

    @Override
    public int liveCount(String thingId, String attribute) {
        return liveOrNone(thingId, attribute).size();
    }

    @Override
    public boolean isThing(String id) {
        return hasThing(id);
    }

    @Override
    public Optional<StatementRef> statementSubject(String statementId) {
        Statement s = statements.get(statementId);
        return s == null || retracted.contains(statementId)
                ? Optional.empty()
                : Optional.of(new StatementRef(s.subject(), s.attribute()));
    }

    @Override
    public Optional<String> labelOf(String id) {
        return liveOrNone(id, Core.LABEL).stream()
                .filter(v -> v instanceof Text)
                .map(v -> ((Text) v).v())
                .findFirst();
    }

    /** The ids the thing's live ref values under the attribute point to; none for an unknown thing. */
    private Set<String> refs(String thing, String attribute) {
        Set<String> ids = new LinkedHashSet<>();
        for (Value v : liveOrNone(thing, attribute)) {
            if (v instanceof Ref(Id(String target))) {
                ids.add(target);
            }
        }
        return ids;
    }

    /** {@link #live}, or no values for an unknown thing. */
    private List<Value> liveOrNone(String thing, String attribute) {
        return things.containsKey(thing) ? live(thing, attribute) : List.of();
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
