package khora.codegen;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import khora.event.Identity.Temp;
import khora.event.Tuple;
import khora.event.Value;
import khora.ontology.Core;

/**
 * The ontology the generator reads: the core list from {@link Core#seedTuples()}, then each file in
 * order, as {@code assert --file} would load them. Within one source a ref is a temp name
 * ({@code {"ref": "_:x"}}); across sources it is a class label ({@code {"class": "<label>"}}),
 * resolved against the sources read before, as the CLI resolves it against the stored classes.
 *
 * <p>A thing is named by a key {@code <source>:<temp>}; the core's source is {@code core}.
 */
final class Model {

    /** A property a class's instances may have. */
    record Property(String label, Optional<String> range, Optional<BigDecimal> maxCount) {}

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final Map<String, String> labels = new HashMap<>();
    /** Thing key to attribute to the keys its refs name. */
    private final Map<String, Map<String, List<String>>> refs = new HashMap<>();
    private final Map<String, BigDecimal> maxCounts = new HashMap<>();
    /** The things each source creates, in order. */
    private final List<List<String>> created = new ArrayList<>();

    private Model() {}

    /**
     * The core list and the files, read in order.
     *
     * @throws IllegalArgumentException when a file is not tuples of the {@code assert --file} form,
     *     or a class label is unknown or ambiguous among the sources before it
     * @throws UncheckedIOException when a file cannot be read
     */
    static Model read(List<Path> files) {
        Model m = new Model();
        m.readCore();
        for (int i = 0; i < files.size(); i++) {
            m.readFile(String.valueOf(i + 1), files.get(i));
        }
        return m;
    }

    /** The key of the core thing whose seed temp key is {@code key}. */
    static String core(String key) {
        return "core:_:" + key;
    }

    /** The classes the last source creates, in order. */
    List<String> lastClasses() {
        return created.getLast().stream().filter(k -> isA(k, core("Class"))).toList();
    }

    String label(String key) {
        return labels.get(key);
    }

    /**
     * The properties whose {@code domain} is the class or one of its superclasses, or that have no
     * domain, except {@code type}; core properties first, then in source order.
     */
    List<Property> propertiesOf(String classKey) {
        Set<String> classes = superClassesOf(classKey);
        List<Property> out = new ArrayList<>();
        for (List<String> source : created) {
            for (String p : source) {
                if (!isA(p, core("Property")) || Core.TYPE.equals(labels.get(p))) {
                    continue;
                }
                Optional<String> domain = first(p, Core.DOMAIN);
                if (domain.isEmpty() || classes.contains(domain.get())) {
                    out.add(new Property(labels.get(p), first(p, Core.RANGE), Optional.ofNullable(maxCounts.get(p))));
                }
            }
        }
        return out;
    }

    // ---- reading ----

    private void readCore() {
        List<String> things = new ArrayList<>();
        for (Tuple t : Core.seedTuples()) {
            String subject = "core:" + ((Temp) t.identity()).name();
            if (t.attribute().isEmpty()) {
                things.add(subject);
                continue;
            }
            switch (t.value().orElseThrow()) {
                case Value.Ref(Temp target) -> addRef(subject, t.attribute().get(), "core:" + target.name());
                case Value.Text(String text) -> addText(subject, t.attribute().get(), text);
                default -> {}
            }
        }
        created.add(things);
    }

    private void readFile(String source, Path file) {
        JsonNode root;
        try {
            root = MAPPER.readTree(Files.readString(file));
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read " + file, e);
        }
        if (root == null || !root.isArray()) {
            throw new IllegalArgumentException(file + ": tuples must be a JSON array of arrays");
        }
        List<String> things = new ArrayList<>();
        int index = 0;
        for (JsonNode t : root) {
            String where = file + ": tuple " + index++ + ": ";
            if (!t.isArray() || (t.size() != 1 && t.size() != 3) || !t.get(0).isTextual()
                    || (t.size() == 3 && !t.get(1).isTextual())) {
                throw new IllegalArgumentException(where + "must be [identity] or [identity, attribute, value]");
            }
            String subject = key(source, where, t.get(0).asText());
            if (t.size() == 1) {
                things.add(subject);
                continue;
            }
            String attribute = t.get(1).asText();
            JsonNode v = t.get(2);
            if (v.has("class")) {
                // Only the sources read before this file count, as on load.
                addRef(subject, attribute, classNamed(where, v.get("class").asText()));
            } else if (v.has("ref")) {
                addRef(subject, attribute, key(source, where, v.get("ref").asText()));
            } else if (v.has("text")) {
                addText(subject, attribute, v.get("text").asText());
            } else if (v.has("number") && attribute.equals(Core.MAX_COUNT)) {
                maxCounts.put(subject, v.get("number").decimalValue());
            }
        }
        created.add(things);
    }

    /** A temp name's key; a stored id cannot be resolved at build time. */
    private static String key(String source, String where, String identity) {
        if (!identity.startsWith("_:")) {
            throw new IllegalArgumentException(
                    where + "the generator reads no stored ids (" + identity + "); refer to a class by {\"class\": label}");
        }
        return source + ":" + identity;
    }

    private String classNamed(String where, String label) {
        List<String> found = created.stream()
                .flatMap(List::stream)
                .filter(k -> label.equals(labels.get(k)) && isA(k, core("Class")))
                .toList();
        if (found.isEmpty()) {
            throw new IllegalArgumentException(where + "no class has the label " + label);
        }
        if (found.size() > 1) {
            throw new IllegalArgumentException(where + "ambiguous class label " + label + ": " + found);
        }
        return found.getFirst();
    }

    private void addRef(String subject, String attribute, String target) {
        refs.computeIfAbsent(subject, k -> new HashMap<>()).computeIfAbsent(attribute, k -> new ArrayList<>()).add(target);
    }

    private void addText(String subject, String attribute, String text) {
        if (attribute.equals(Core.LABEL)) {
            labels.putIfAbsent(subject, text);
        }
    }

    // ---- classes ----

    private List<String> refsOf(String key, String attribute) {
        return refs.getOrDefault(key, Map.of()).getOrDefault(attribute, List.of());
    }

    private Optional<String> first(String key, String attribute) {
        return refsOf(key, attribute).stream().findFirst();
    }

    /** The class and every class above it through {@code subClassOf}. */
    private Set<String> superClassesOf(String cls) {
        Set<String> out = new LinkedHashSet<>();
        Deque<String> todo = new ArrayDeque<>(List.of(cls));
        while (!todo.isEmpty()) {
            String c = todo.pop();
            if (out.add(c)) {
                todo.addAll(refsOf(c, Core.SUB_CLASS_OF));
            }
        }
        return out;
    }

    /** Whether {@code cls} is among the classes of the thing's types. */
    private boolean isA(String thing, String cls) {
        return refsOf(thing, Core.TYPE).stream().anyMatch(t -> superClassesOf(t).contains(cls));
    }
}
