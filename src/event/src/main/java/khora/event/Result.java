package khora.event;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import khora.event.Action.Answer;
import khora.event.Identity.Id;
import khora.event.Value.Ref;

/** The things an answer returns. */
public record Result(List<Thing> things) {

    /**
     * A thing with its attribute values; {@code expanded} maps a ref target id to that thing, one
     * level deep.
     */
    public record Thing(String id, Map<String, List<Value>> attributes, Map<String, Thing> expanded) {}

    /**
     * The result an answer returned, read back from its statement ids: each of its things, in order,
     * with its listed statements grouped by attribute, and each ref target among its values expanded
     * with the target's listed statements, one level deep.
     *
     * @throws IllegalStateException when a listed statement is not known to {@code statements}, is
     *     listed twice, or is about a thing the answer neither matched nor expanded
     */
    public static Result of(Answer answer, Statements statements) {
        Map<String, List<Statement>> bySubject = new LinkedHashMap<>();
        Set<String> seen = new HashSet<>();
        for (String id : answer.statements()) {
            if (!seen.add(id)) {
                throw new IllegalStateException("statement " + id + " is listed twice");
            }
            Statement s = statements.statement(id)
                    .orElseThrow(() -> new IllegalStateException("statement " + id + " is not known"));
            bySubject.computeIfAbsent(s.subject(), k -> new ArrayList<>()).add(s);
        }
        Set<String> returned = new HashSet<>(answer.things());
        for (String id : answer.things()) {
            for (Statement s : bySubject.getOrDefault(id, List.of())) {
                if (s.value() instanceof Ref(Id(String target))) {
                    returned.add(target);
                }
            }
        }
        for (List<Statement> about : bySubject.values()) {
            Statement s = about.getFirst();
            if (!returned.contains(s.subject())) {
                throw new IllegalStateException("statement " + s.id() + " is about " + s.subject()
                        + ", which the answer neither matched nor expanded");
            }
        }
        List<Thing> things = new ArrayList<>();
        for (String id : answer.things()) {
            List<Statement> own = bySubject.getOrDefault(id, List.of());
            Map<String, Thing> expanded = new LinkedHashMap<>();
            for (Statement s : own) {
                if (s.value() instanceof Ref(Id(String target))) {
                    expanded.computeIfAbsent(target,
                            t -> new Thing(t, attributes(bySubject.getOrDefault(t, List.of())), Map.of()));
                }
            }
            things.add(new Thing(id, attributes(own), expanded));
        }
        return new Result(List.copyOf(things));
    }

    private static Map<String, List<Value>> attributes(List<Statement> statements) {
        Map<String, List<Value>> grouped = new LinkedHashMap<>();
        for (Statement s : statements) {
            grouped.computeIfAbsent(s.attribute(), a -> new ArrayList<>()).add(s.value());
        }
        Map<String, List<Value>> frozen = new LinkedHashMap<>();
        grouped.forEach((a, values) -> frozen.put(a, List.copyOf(values)));
        return frozen;
    }
}
