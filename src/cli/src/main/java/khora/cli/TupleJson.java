package khora.cli;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import khora.event.EventJson;
import khora.event.Identity;
import khora.event.Identity.Id;
import khora.event.Identity.Temp;
import khora.event.Tuple;
import khora.event.Value;
import khora.sdk.Tuples;

/**
 * Reads the tuples of one assert from the command line or a file: a JSON array of {@code [identity]}
 * (create) or {@code [identity, attribute, value]}, the value in {@link EventJson}'s value form or
 * {@code {"class": "<label>"}}, a ref to the stored class with that label. The tuples are built
 * through {@link Tuples}, so its checks apply.
 *
 * <p>Reading is in two steps: {@link #parse} needs nothing stored, {@link #read} resolves class
 * labels through the caught-up graph.
 */
final class TupleJson {

    /** Same number handling as {@link EventJson}, so numbers keep their exact digits. */
    private static final ObjectMapper MAPPER = EventJson.mapperBuilder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    private static final String CLASS = "class";

    private TupleJson() {}

    /**
     * The JSON array of tuples in {@code json}.
     *
     * @throws IllegalArgumentException when {@code json} is not valid JSON or not an array
     */
    static JsonNode parse(String json) {
        JsonNode root;
        try {
            root = MAPPER.readTree(json);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("invalid JSON: " + e.getOriginalMessage());
        }
        if (root == null || !root.isArray()) {
            throw new IllegalArgumentException("tuples must be a JSON array of arrays");
        }
        return root;
    }

    /**
     * The tuples of {@code root}, from {@link #parse}. An identity or ref target starting with
     * {@code _:} is a new thing's temp name; any other is a stored id. Stored ids are not checked
     * here: only the graph knows them.
     *
     * @param classNamed the stored class id for a label, empty when no class has it; it throws
     *     {@link IllegalArgumentException} when the label is ambiguous
     * @throws IllegalArgumentException when a tuple is not of that shape, a create names a stored
     *     id, a class label is unknown or ambiguous, or {@link Tuples#build} refuses the tuples
     */
    static List<Tuple> read(JsonNode root, Function<String, Optional<String>> classNamed) {
        Tuples tuples = new Tuples();
        int index = 0;
        for (JsonNode t : root) {
            add(tuples, index++, t, classNamed);
        }
        return tuples.build();
    }

    private static void add(Tuples tuples, int index, JsonNode t, Function<String, Optional<String>> classNamed) {
        String where = "tuple " + index + ": ";
        if (!t.isArray() || (t.size() != 1 && t.size() != 3)) {
            throw new IllegalArgumentException(where + "must be [identity] or [identity, attribute, value]");
        }
        if (!t.get(0).isTextual()) {
            throw new IllegalArgumentException(where + "identity must be a string");
        }
        String identity = t.get(0).asText();
        boolean isNew = identity.startsWith("_:");
        if (t.size() == 1) {
            if (!isNew) {
                throw new IllegalArgumentException(
                        where + "a create names a new thing (_:…), not the stored id " + identity);
            }
            tuples.create(identity);
            return;
        }
        if (!t.get(1).isTextual()) {
            throw new IllegalArgumentException(where + "attribute must be a string");
        }
        Identity subject = isNew ? new Temp(identity) : new Id(identity);
        tuples.set(subject, t.get(1).asText(), value(where, t.get(2), classNamed));
    }

    private static Value value(String where, JsonNode node, Function<String, Optional<String>> classNamed) {
        try {
            if (node.isObject() && node.size() == 1 && node.has(CLASS)) {
                return classRef(node.get(CLASS), classNamed);
            }
            return EventJson.readValue(node);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(where + e.getMessage());
        }
    }

    private static Value classRef(JsonNode label, Function<String, Optional<String>> classNamed) {
        if (!label.isTextual()) {
            throw new IllegalArgumentException("a class label must be a string: " + label);
        }
        String id = classNamed.apply(label.asText())
                .orElseThrow(() -> new IllegalArgumentException("no class has the label " + label.asText()));
        return new Value.Ref(new Id(id));
    }
}
