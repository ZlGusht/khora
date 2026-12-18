package khora.event;

import java.util.List;
import java.util.Map;

/** The things an answer returns. */
public record Result(List<Thing> things) {

    /**
     * A thing with its attribute values; {@code expanded} maps a ref target id to that thing, one
     * level deep.
     */
    public record Thing(String id, Map<String, List<Value>> attributes, Map<String, Thing> expanded) {}
}
