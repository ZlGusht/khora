package khora.cli;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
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

/**
 * A query result as text for people: one block per thing, a blank line between things. A block is
 * {@code <id>  <kinds>} then one {@code   <attribute>: <values>} line per attribute other than
 * {@code kind}, in the order the graph returns them.
 */
final class ResultText {

    private static final String KIND = "kind";
    private static final String LABEL = "label";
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
            List<Value> kinds = thing.attributes().getOrDefault(KIND, List.of());
            lines.add(thing.id() + "  " + (kinds.isEmpty() ? "(no kind)" : join(kinds, thing, zone)));
            thing.attributes().forEach((attribute, values) -> {
                if (!attribute.equals(KIND)) {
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

    /** {@code <label> (<id>)}, else {@code <kind> (<id>)}, else {@code <id>}, from the expanded thing. */
    private static String ref(String id, Thing owner, ZoneId zone) {
        Thing target = owner.expanded().get(id);
        if (target == null) {
            return id;
        }
        for (String name : List.of(LABEL, KIND)) {
            List<Value> values = target.attributes().getOrDefault(name, List.of());
            if (!values.isEmpty()) {
                return join(values, target, zone) + " (" + id + ")";
            }
        }
        return id;
    }

    private static String id(Identity identity) {
        return switch (identity) {
            case Id i -> i.value();
            case Temp t -> t.name();
        };
    }
}
