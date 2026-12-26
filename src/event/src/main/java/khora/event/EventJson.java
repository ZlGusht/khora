package khora.event;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.cfg.JsonNodeFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import khora.event.Action.Answer;
import khora.event.Action.Assert;
import khora.event.Action.Read;
import khora.event.Identity.Id;
import khora.event.Identity.Temp;
import khora.event.Query.ByType;
import khora.event.Query.RelatedTo;
import khora.event.Result.Thing;
import khora.event.Value.InstantValue;
import khora.event.Value.Ref;
import khora.event.Value.Text;

/**
 * The JSON form of an event. Every type is mapped by hand to and from a Jackson tree; there is no
 * reflection-based or polymorphic typing. An empty Optional is an absent key.
 *
 * <p>Shape: {@code {"id", "trigger"?, "recorded"?, "occurred"?, "body": {"by": {"id",
 * "onBehalfOf"?}, "action": {"assert": [tuple]} | {"read": query} | {"answer": {"things": [thing]}}}}}.
 * A value is {@code {"text":…}}, {@code {"number":…}}, {@code {"instant":"ISO-8601"}} or {@code
 * {"ref":"_:x" | "<uuid>/<n>"}}.
 */
public final class EventJson {

    private static final ObjectMapper MAPPER = mapperBuilder().build();

    private EventJson() {}

    /** A mapper builder with the number handling of the event form, so numbers keep their exact digits. */
    public static JsonMapper.Builder mapperBuilder() {
        return JsonMapper.builder()
                .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .disable(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES);
    }

    public static String write(Event event) {
        try {
            return MAPPER.writeValueAsString(event(event));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("cannot write event " + event.id(), e);
        }
    }

    public static Event read(String json) {
        JsonNode node;
        try {
            node = MAPPER.readTree(json);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("not valid JSON: " + e.getOriginalMessage(), e);
        }
        return event(node);
    }

    /** Reads an event from a JSON tree already parsed, in the form {@link #write(Event)} gives. */
    public static Event read(JsonNode node) {
        return event(node);
    }

    /** The JSON form of a result, {@code {"things": [thing]}}, on one line. */
    public static String write(Result result) {
        try {
            return MAPPER.writeValueAsString(result(result));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("cannot write result", e);
        }
    }

    /**
     * Reads a value from its JSON form; an identity starting with {@code _:} in a ref is a temp.
     *
     * @throws IllegalArgumentException when the node is not one of the four value forms
     */
    public static Value readValue(JsonNode node) {
        if (!node.isObject()) {
            throw new IllegalArgumentException("value must be an object: " + node);
        }
        return value(node);
    }

    // ---- write ----

    private static ObjectNode event(Event event) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("id", event.id().toString());
        event.trigger().ifPresent(t -> node.put("trigger", t.toString()));
        event.recorded().ifPresent(t -> node.put("recorded", t.toString()));
        event.occurred().ifPresent(t -> node.put("occurred", t.toString()));
        ObjectNode body = node.putObject("body");
        ObjectNode by = body.putObject("by");
        by.put("id", event.body().by().id());
        event.body().by().onBehalfOf().ifPresent(o -> by.put("onBehalfOf", o));
        body.set("action", action(event.body().action()));
        return node;
    }

    private static ObjectNode action(Action action) {
        ObjectNode node = MAPPER.createObjectNode();
        switch (action) {
            case Assert a -> {
                ArrayNode tuples = node.putArray("assert");
                a.tuples().forEach(t -> tuples.add(tuple(t)));
            }
            case Read r -> node.set("read", query(r.query()));
            case Answer a -> node.set("answer", answer(a));
        }
        return node;
    }

    private static ObjectNode tuple(Tuple tuple) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("identity", identity(tuple.identity()));
        tuple.attribute().ifPresent(a -> node.put("attribute", a));
        tuple.value().ifPresent(v -> node.set("value", value(v)));
        return node;
    }

    private static String identity(Identity identity) {
        return switch (identity) {
            case Temp t -> t.name();
            case Id i -> i.value();
        };
    }

    private static ObjectNode value(Value value) {
        ObjectNode node = MAPPER.createObjectNode();
        switch (value) {
            case Text t -> node.put("text", t.v());
            case Value.Number n -> node.put("number", n.v());
            case InstantValue i -> node.put("instant", i.v().toString());
            case Ref r -> node.put("ref", identity(r.target()));
        }
        return node;
    }

    private static ObjectNode query(Query query) {
        ObjectNode node = MAPPER.createObjectNode();
        switch (query) {
            case ByType b -> {
                ObjectNode byType = node.putObject("byType");
                byType.put("type", b.classId());
                b.scopeId().ifPresent(s -> byType.put("scope", s));
                b.timeAttribute().ifPresent(a -> byType.put("timeAttribute", a));
                b.from().ifPresent(f -> byType.put("from", f.toString()));
                b.to().ifPresent(t -> byType.put("to", t.toString()));
            }
            case RelatedTo r -> {
                ObjectNode relatedTo = node.putObject("relatedTo");
                relatedTo.put("thingId", r.thingId());
                relatedTo.put("attribute", r.attribute());
            }
        }
        return node;
    }

    private static ObjectNode answer(Answer a) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("position", a.position());
        ArrayNode things = node.putArray("things");
        a.things().forEach(things::add);
        ArrayNode statements = node.putArray("statements");
        a.statements().forEach(statements::add);
        return node;
    }

    private static ObjectNode result(Result result) {
        ObjectNode node = MAPPER.createObjectNode();
        ArrayNode things = node.putArray("things");
        result.things().forEach(t -> things.add(thing(t)));
        return node;
    }

    private static ObjectNode thing(Thing thing) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("id", thing.id());
        ObjectNode attributes = node.putObject("attributes");
        thing.attributes().forEach((name, values) -> {
            ArrayNode array = attributes.putArray(name);
            values.forEach(v -> array.add(value(v)));
        });
        ObjectNode expanded = node.putObject("expanded");
        thing.expanded().forEach((id, t) -> expanded.set(id, thing(t)));
        return node;
    }

    // ---- read ----

    private static Event event(JsonNode node) {
        JsonNode body = required(node, "body");
        JsonNode by = required(body, "by");
        return new Event(
                eventId(text(node, "id")),
                optionalText(node, "trigger").map(EventJson::eventId),
                optionalText(node, "recorded").map(Instant::parse),
                optionalText(node, "occurred").map(Instant::parse),
                new Emitted(
                        new Actor(text(by, "id"), optionalText(by, "onBehalfOf")),
                        action(required(body, "action"))));
    }

    private static EventId eventId(String text) {
        return new EventId(UUID.fromString(text));
    }

    private static Action action(JsonNode node) {
        if (node.has("assert")) {
            return new Assert(list(required(node, "assert"), EventJson::tuple));
        }
        if (node.has("read")) {
            return new Read(query(required(node, "read")));
        }
        if (node.has("answer")) {
            JsonNode answer = required(node, "answer");
            return new Answer(position(answer), list(required(answer, "things"), EventJson::id),
                    list(required(answer, "statements"), EventJson::id));
        }
        throw new IllegalArgumentException("action must be assert, read or answer: " + node);
    }

    private static Tuple tuple(JsonNode node) {
        Optional<Value> value =
                node.hasNonNull("value") ? Optional.of(value(node.get("value"))) : Optional.empty();
        return new Tuple(identity(text(node, "identity")), optionalText(node, "attribute"), value);
    }

    private static Identity identity(String text) {
        return text.startsWith("_:") ? new Temp(text) : new Id(text);
    }

    private static Value value(JsonNode node) {
        if (node.has("text")) {
            return new Text(text(node, "text"));
        }
        if (node.has("number")) {
            JsonNode number = node.get("number");
            if (!number.isNumber()) {
                throw new IllegalArgumentException("number must be a JSON number: " + node);
            }
            return new Value.Number(number.decimalValue());
        }
        if (node.has("instant")) {
            return new InstantValue(Instant.parse(text(node, "instant")));
        }
        if (node.has("ref")) {
            return new Ref(identity(text(node, "ref")));
        }
        throw new IllegalArgumentException("value must be text, number, instant or ref: " + node);
    }

    private static Query query(JsonNode node) {
        if (node.has("byType")) {
            JsonNode b = node.get("byType");
            return new ByType(
                    text(b, "type"),
                    optionalText(b, "scope"),
                    optionalText(b, "timeAttribute"),
                    optionalText(b, "from").map(Instant::parse),
                    optionalText(b, "to").map(Instant::parse));
        }
        if (node.has("relatedTo")) {
            JsonNode r = node.get("relatedTo");
            return new RelatedTo(text(r, "thingId"), text(r, "attribute"));
        }
        throw new IllegalArgumentException("query must be byType or relatedTo: " + node);
    }

    private static String id(JsonNode node) {
        if (!node.isTextual()) {
            throw new IllegalArgumentException("an id must be a string: " + node);
        }
        return node.asText();
    }

    private static long position(JsonNode answer) {
        JsonNode p = required(answer, "position");
        if (!p.isIntegralNumber() || !p.canConvertToLong() || p.longValue() < 0) {
            throw new IllegalArgumentException("\"position\" must be a whole number, 0 or more, in " + answer);
        }
        return p.longValue();
    }

    // ---- helpers ----

    private static JsonNode required(JsonNode node, String field) {
        JsonNode child = node.get(field);
        if (child == null || child.isNull()) {
            throw new IllegalArgumentException("missing \"" + field + "\" in " + node);
        }
        return child;
    }

    private static String text(JsonNode node, String field) {
        JsonNode child = required(node, field);
        if (!child.isTextual()) {
            throw new IllegalArgumentException("\"" + field + "\" must be a string in " + node);
        }
        return child.asText();
    }

    private static Optional<String> optionalText(JsonNode node, String field) {
        return node.hasNonNull(field) ? Optional.of(text(node, field)) : Optional.empty();
    }

    private static <T> List<T> list(JsonNode array, Function<JsonNode, T> element) {
        if (!array.isArray()) {
            throw new IllegalArgumentException("expected an array: " + array);
        }
        List<T> items = new ArrayList<>();
        array.forEach(n -> items.add(element.apply(n)));
        return List.copyOf(items);
    }
}
