package khora.cli;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.cfg.JsonNodeFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.util.List;
import khora.event.EventJson;
import khora.event.Identity;
import khora.event.Identity.Id;
import khora.event.Identity.Temp;
import khora.event.Tuple;
import khora.event.Value;
import khora.sdk.Tuples;

/**
 * Reads the tuples of one assert from the command line: a JSON array of {@code [identity]} (create)
 * or {@code [identity, attribute, value]}, the value in {@link EventJson}'s value form. The tuples
 * are built through {@link Tuples}, so its checks apply.
 */
final class TupleJson {

    /** Same number handling as {@link EventJson}, so numbers keep their exact digits. */
    private static final ObjectMapper MAPPER = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .disable(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
            .build();

    private TupleJson() {}

    /**
     * An identity or ref target starting with {@code _:} is a new thing's temp name; any other is a
     * stored id. Stored ids are not checked here: only the graph knows them.
     *
     * @throws IllegalArgumentException when {@code json} is not valid JSON, not of that shape, a
     *     create names a stored id, or {@link Tuples#build} refuses the tuples
     */
    static List<Tuple> read(String json) {
        JsonNode root;
        try {
            root = MAPPER.readTree(json);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("invalid JSON: " + e.getOriginalMessage());
        }
        if (root == null || !root.isArray()) {
            throw new IllegalArgumentException("tuples must be a JSON array of arrays");
        }
        Tuples tuples = new Tuples();
        int index = 0;
        for (JsonNode t : root) {
            add(tuples, index++, t);
        }
        return tuples.build();
    }

    private static void add(Tuples tuples, int index, JsonNode t) {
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
        tuples.set(subject, t.get(1).asText(), value(where, t.get(2)));
    }

    private static Value value(String where, JsonNode node) {
        try {
            return EventJson.readValue(node);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(where + e.getMessage());
        }
    }
}
