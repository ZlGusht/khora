package khora.cli;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import khora.event.Identity;
import khora.event.Identity.Id;
import khora.event.Identity.Temp;
import khora.event.Result;
import khora.event.Result.Thing;
import khora.event.Value;
import khora.event.Value.InstantValue;
import khora.event.Value.Number;
import khora.event.Value.Ref;
import khora.event.Value.Text;
import khora.ontology.Core;

/**
 * A query result as text for people: one block per thing, a blank line between things. A block is
 * {@code <id>  <types>}, each type by its class's label, then one {@code   <attribute>: <values>}
 * line per attribute other than {@code type}, in the order the graph returns them.
 */
final class ResultText {

    private static final String TYPE = Core.TYPE;
    private static final String LABEL = Core.LABEL;
    private static final DateTimeFormatter MINUTES = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private ResultText() {}

    /** The lines of {@code result}; instants are shown in {@code zone}. */
    static List<String> lines(Result result, ZoneId zone) {
        if (result.things().isEmpty()) {
            return List.of("nothing found");
        }
        List<String> lines = new ArrayList<>();
        for (Thing thing : result.things()) {
            if (!lines.isEmpty()) {
                lines.add("");
            }
            List<Value> types = thing.attributes().getOrDefault(TYPE, List.of());
            lines.add(thing.id() + "  " + (types.isEmpty()
                    ? "(no type)"
                    : types.stream().map(t -> typeName(t, thing, zone)).collect(Collectors.joining(", "))));
            thing.attributes().forEach((attribute, values) -> {
                if (!attribute.equals(TYPE)) {
                    lines.add("  " + attribute + ": " + join(values, thing, zone));
                }
            });
        }
        return lines;
    }

    private static String join(List<Value> values, Thing owner, ZoneId zone) {
        return values.stream().map(v -> value(v, owner, zone)).collect(Collectors.joining(", "));
    }

    private static String value(Value v, Thing owner, ZoneId zone) {
        return switch (v) {
            case Text t -> t.v();
            case Number n -> n.v().toPlainString();
            case InstantValue i -> MINUTES.format(i.v().atZone(zone));
            case Ref r -> ref(id(r.target()), owner, zone);
        };
    }

    /** A type value as its class's label, from the expanded class; else as its id. */
    private static String typeName(Value type, Thing owner, ZoneId zone) {
        if (!(type instanceof Ref r)) {
            return value(type, owner, zone);
        }
        String id = id(r.target());
        return label(id, owner, zone).orElse(id);
    }

    /** {@code <label> (<id>)}, else {@code <id>}, from the expanded thing. */
    private static String ref(String id, Thing owner, ZoneId zone) {
        return label(id, owner, zone).map(l -> l + " (" + id + ")").orElse(id);
    }

    /** The labels of the expanded thing {@code id}, joined; empty when it is not expanded or has none. */
    private static Optional<String> label(String id, Thing owner, ZoneId zone) {
        Thing target = owner.expanded().get(id);
        List<Value> labels = target == null ? List.of() : target.attributes().getOrDefault(LABEL, List.of());
        return labels.isEmpty() ? Optional.empty() : Optional.of(join(labels, target, zone));
    }

    private static String id(Identity identity) {
        return switch (identity) {
            case Id i -> i.value();
            case Temp t -> t.name();
        };
    }
}
