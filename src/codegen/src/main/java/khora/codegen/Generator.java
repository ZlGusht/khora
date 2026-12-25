package khora.codegen;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import javax.lang.model.SourceVersion;

/**
 * Writes the Java source of the types for the classes the last ontology file defines: one final
 * class per Class, with {@code create} and one typed setter per Property its instances may have,
 * and one {@code Types} class that binds every class label to its stored id.
 *
 * <p>The generated code uses only {@code khora.sdk.Tuples}, {@code khora.event.Value} (with its
 * {@code Identity}) and {@code khora.ontology.OntologyView}. It is compile-time help only: the
 * run-time check still runs on the tuples it builds.
 */
final class Generator {

    private static final String TUPLES = "khora.sdk.Tuples";
    private static final String VALUE = "khora.event.Value";
    private static final String IDENTITY = "khora.event.Identity";
    private static final String TYPES = "Types";

    /** The Java type and the {@code Value} a literal range takes. */
    private record Literal(String javaType, String valueRecord) {}

    private static final Map<String, Literal> LITERALS = Map.of(
            Model.core("Text"), new Literal("String", "Text"),
            Model.core("Number"), new Literal("java.math.BigDecimal", "Number"),
            Model.core("Instant"), new Literal("java.time.Instant", "InstantValue"));

    private Generator() {}

    /**
     * The sources, by simple class name: one per class of the last file, then {@code Types}.
     *
     * @throws IllegalArgumentException when the files cannot be read as ontologies, or a label does
     *     not make a Java name
     */
    static Map<String, String> generate(String pkg, List<Path> files) {
        Model model = Model.read(files);
        List<String> classes = model.lastClasses();
        Map<String, String> generated = new LinkedHashMap<>();
        for (String c : classes) {
            generated.put(className(model.label(c)), c);
        }
        Map<String, String> sources = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : generated.entrySet()) {
            sources.put(e.getKey(), classSource(pkg, model, e.getKey(), e.getValue(), generated));
        }
        sources.put(TYPES, typesSource(pkg, generated.keySet()));
        return sources;
    }

    // ---- one class ----

    private static String classSource(
            String pkg, Model model, String name, String classKey, Map<String, String> generated) {
        StringBuilder s = new StringBuilder(header(pkg));
        s.append("""
                /** A new {@code %1$s}: adds its tuples to a {@link %2$s}. */
                public final class %1$s {

                    private final %2$s t;
                    private final String temp;

                    private %1$s(%2$s t, String temp) {
                        this.t = t;
                        this.temp = temp;
                    }

                    /** Adds the tuples creating a new %1$s named {@code temp} (starting with {@code _:}), with its type. */
                    public static %1$s create(%2$s t, String temp, Types types) {
                        t.create(temp);
                        t.set(temp, "type", new %3$s.Ref(new %4$s.Id(types.%5$s())));
                        return new %1$s(t, temp);
                    }

                    /** This thing's temp name. */
                    public String temp() {
                        return temp;
                    }
                """.formatted(name, TUPLES, VALUE, IDENTITY, accessor(name)));
        Set<String> methods = new HashSet<>(Set.of("create", "temp"));
        for (Model.Property p : model.propertiesOf(classKey)) {
            String method = methodName(p.label());
            if (!methods.add(method)) {
                throw new IllegalArgumentException(
                        "class " + name + ": two properties make the setter " + method + ", the last is " + p.label());
            }
            setters(s, model, name, p, method, generated);
        }
        return s.append("}\n").toString();
    }

    private static void setters(
            StringBuilder s, Model model, String name, Model.Property p, String method, Map<String, String> generated) {
        String max = p.maxCount().map(m -> ", at most " + m.toPlainString()).orElse("");
        Optional<String> range = p.range();
        if (range.isEmpty()) {
            setter(s, name, method, "any value" + max, VALUE, p.label(), "v");
            return;
        }
        Literal literal = LITERALS.get(range.get());
        if (literal != null) {
            setter(s, name, method, model.label(range.get()) + max, literal.javaType(), p.label(),
                    "new " + VALUE + "." + literal.valueRecord() + "(v)");
            return;
        }
        String rangeLabel = model.label(range.get());
        generated.entrySet().stream()
                .filter(e -> e.getValue().equals(range.get()))
                .findFirst()
                .ifPresent(e -> setter(s, name, method, "a new " + e.getKey() + max, e.getKey(), p.label(),
                        "new " + VALUE + ".Ref(new " + IDENTITY + ".Temp(v.temp()))"));
        setter(s, name, method, "the stored id of a " + rangeLabel + max, "String", p.label(),
                "new " + VALUE + ".Ref(new " + IDENTITY + ".Id(v))");
    }

    private static void setter(
            StringBuilder s, String name, String method, String doc, String type, String attribute, String value) {
        s.append("""

                    /** Sets {@code %5$s}: %2$s. */
                    public %1$s %3$s(%4$s v) {
                        java.util.Objects.requireNonNull(v, "%5$s");
                        t.set(temp, "%5$s", %6$s);
                        return this;
                    }
                """.formatted(name, doc, method, type, attribute, value));
    }

    // ---- Types ----

    private static String typesSource(String pkg, Set<String> names) {
        StringBuilder s = new StringBuilder(header(pkg));
        s.append("""
                /** The stored ids of the generated classes, looked up by label in the stored ontology. */
                public final class Types {
                """);
        for (String n : names) {
            s.append("\n    private final String ").append(accessor(n)).append(";");
        }
        String params = String.join(", ", names.stream().map(n -> "String " + accessor(n)).toList());
        s.append("\n\n    private Types(").append(params).append(") {");
        for (String n : names) {
            s.append("\n        this.").append(accessor(n)).append(" = ").append(accessor(n)).append(";");
        }
        String args = String.join(", ", names.stream().map(n -> "id(view, \"" + n + "\")").toList());
        s.append("""

                    }

                    /**
                     * Looks up every generated class by its label in {@code view}.
                     *
                     * @throws IllegalStateException when a label names no class (its ontology is not loaded), or more than one
                     */
                    public static Types bind(khora.ontology.OntologyView view) {
                        return new Types(%s);
                    }
                """.formatted(args));
        for (String n : names) {
            s.append("""

                        /** The stored id of the class {@code %1$s}. */
                        public String %2$s() {
                            return %2$s;
                        }
                    """.formatted(n, accessor(n)));
        }
        s.append("""

                    private static String id(khora.ontology.OntologyView view, String label) {
                        java.util.List<String> ids = view.classesNamed(label);
                        if (ids.isEmpty()) {
                            throw new IllegalStateException("no class has the label " + label + "; load its ontology first");
                        }
                        if (ids.size() > 1) {
                            throw new IllegalStateException("ambiguous class label " + label + ": " + String.join(", ", ids));
                        }
                        return ids.getFirst();
                    }
                }
                """);
        return s.toString();
    }

    // ---- names ----

    private static String header(String pkg) {
        return "// Generated by khora.codegen from the ontology files. Do not edit.\npackage " + pkg + ";\n\n";
    }

    /** The class label as a class name; it must be a Java name already. */
    private static String className(String label) {
        if (label == null || !SourceVersion.isName(label) || label.contains(".") || label.equals(TYPES)) {
            throw new IllegalArgumentException("class label " + label + " does not make a Java class name");
        }
        return label;
    }

    /** {@code Note} → {@code note}: the Types accessor of a class. */
    private static String accessor(String className) {
        String name = Character.toLowerCase(className.charAt(0)) + className.substring(1);
        if (!SourceVersion.isName(name)) {
            throw new IllegalArgumentException("class label " + className + " does not make a Java method name");
        }
        return name;
    }

    /** {@code eaten_at} → {@code eatenAt}. */
    private static String methodName(String label) {
        StringBuilder out = new StringBuilder();
        boolean upper = false;
        for (char c : label.toCharArray()) {
            if (c == '_') {
                upper = !out.isEmpty();
            } else {
                out.append(upper ? Character.toUpperCase(c) : c);
                upper = false;
            }
        }
        String name = out.toString();
        if (!SourceVersion.isIdentifier(label) || !SourceVersion.isName(name)) {
            throw new IllegalArgumentException("property label " + label + " does not make a Java method name");
        }
        return name;
    }
}
