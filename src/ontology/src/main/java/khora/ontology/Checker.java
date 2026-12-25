package khora.ontology;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import khora.event.Identity;
import khora.event.Identity.Id;
import khora.event.Identity.Temp;
import khora.event.Tuple;
import khora.event.Value;

/**
 * Checks the tuples of one assert against the ontology an {@link OntologyView} shows. The rules:
 *
 * <ol>
 *   <li>every thing the assert creates has a {@code type} tuple, and every {@code type} value is a
 *       ref to a Class;
 *   <li>every other attribute, except {@link #RETRACTED}, is the label of exactly one Property whose
 *       {@code domain} is absent or a class of the thing;
 *   <li>the value matches the Property's {@code range}: the literal for Text, Number and Instant, else
 *       a ref to a thing of the range class or a subclass;
 *   <li>the thing's live values of the attribute, plus the new ones, minus those this assert
 *       retracts (each retracted statement counted once), are no more than the Property's
 *       {@code maxCount};
 *   <li>every thing the assert creates whose type is Class or Property, or a subclass of either,
 *       has exactly one {@code member_of} in the assert; so does a stored thing the assert types so,
 *       counting its live {@code member_of} values, plus the new ones, minus those the assert retracts.
 * </ol>
 *
 * <p>The core ontology is fixed: a tuple about a core thing, or retracting a core statement (an id
 * starting with {@code <seed id>/}), is refused.
 *
 * <p>Things created in the assert see each other's {@code type} and {@code subClassOf} tuples, so a
 * new class and its first instance can come in one assert. Ontology tuples are checked by the same
 * rules, against the core words.
 */
public final class Checker {

    /** The attribute that retracts the stored statement its tuple's identity names. */
    public static final String RETRACTED = "retracted";

    private static final Map<String, Class<? extends Value>> LITERALS = Map.of(
            Core.TEXT, Value.Text.class,
            Core.NUMBER, Value.Number.class,
            Core.INSTANT, Value.InstantValue.class);

    private static final String CORE_PREFIX = Core.SEED_ID + "/";

    private static final Map<String, String> LITERAL_NAMES = Map.of(
            Core.TEXT, "Text",
            Core.NUMBER, "Number",
            Core.INSTANT, "Instant");

    private final OntologyView view;

    public Checker(OntologyView view) {
        this.view = view;
    }

    /** The refusals of {@code tuples}, in tuple order; an empty list means they are accepted. */
    public List<Refusal> check(List<Tuple> tuples) {
        return new Run(tuples).check();
    }

    /** One check of one assert, with what its tuples say about their own things. */
    private final class Run {

        private final List<Tuple> tuples;
        private final Set<String> created = new HashSet<>();
        private final Map<String, List<String>> localTypes = new HashMap<>();
        private final Map<String, List<String>> localSuperClasses = new HashMap<>();
        private final Map<String, String> localLabels = new HashMap<>();
        private final Map<StatementRef, Integer> retractions = new HashMap<>();
        private final Map<String, List<Integer>> memberships = new HashMap<>();
        private final Map<StatementRef, Integer> added = new HashMap<>();
        private final Set<String> retyped = new HashSet<>();
        private final List<Refusal> refusals = new ArrayList<>();

        Run(List<Tuple> tuples) {
            this.tuples = tuples;
            Set<String> retracted = new HashSet<>();
            for (int i = 0; i < tuples.size(); i++) {
                Tuple t = tuples.get(i);
                String subject = key(t.identity());
                String attribute = t.attribute().orElse(null);
                if (attribute == null) {
                    created.add(subject);
                } else if (attribute.equals(RETRACTED)) {
                    if (retracted.add(subject)) {
                        view.statementSubject(subject).ifPresent(s -> retractions.merge(s, 1, Integer::sum));
                    }
                } else if (attribute.equals(Core.MEMBER_OF)) {
                    memberships.computeIfAbsent(subject, k -> new ArrayList<>()).add(i);
                } else if (attribute.equals(Core.LABEL) && t.value().orElse(null) instanceof Value.Text(String label)) {
                    localLabels.putIfAbsent(subject, label);
                } else if (t.value().orElse(null) instanceof Value.Ref(Identity target)) {
                    if (attribute.equals(Core.TYPE)) {
                        localTypes.computeIfAbsent(subject, k -> new ArrayList<>()).add(key(target));
                    } else if (attribute.equals(Core.SUB_CLASS_OF)) {
                        localSuperClasses.computeIfAbsent(subject, k -> new ArrayList<>()).add(key(target));
                    }
                }
            }
        }

        List<Refusal> check() {
            for (int i = 0; i < tuples.size(); i++) {
                Tuple t = tuples.get(i);
                String subject = key(t.identity());
                if (subject.startsWith(CORE_PREFIX)) {
                    refuse(i, "the core ontology is fixed");
                } else if (t.attribute().isEmpty()) {
                    if (!localTypes.containsKey(subject)) {
                        refuse(i, "thing " + subject + " has no type");
                    } else {
                        checkMembership(i, subject);
                    }
                } else if (!t.attribute().get().equals(RETRACTED)) {
                    checkStatement(i, t);
                    if (t.attribute().get().equals(Core.TYPE)) {
                        checkRetypedMembership(i, subject);
                    }
                }
            }
            refusals.sort(Comparator.comparingInt(Refusal::tupleIndex));
            return List.copyOf(refusals);
        }

        /** A new class or property needs exactly one {@code member_of}; a second one is refused where it stands. */
        private void checkMembership(int i, String subject) {
            Set<String> classes = classesOf(subject);
            if (!classes.contains(Core.CLASS) && !classes.contains(Core.PROPERTY)) {
                return;
            }
            List<Integer> at = memberships.getOrDefault(subject, List.of());
            if (at.isEmpty()) {
                refuse(i, "class or property " + subject + " needs one member_of");
            } else if (at.size() > 1) {
                refuse(at.get(1), "class or property " + subject + " has more than one member_of");
            }
        }

        /**
         * A stored thing this assert types as a Class or Property (or a subclass of either) needs exactly
         * one {@code member_of} after the assert: its live ones, plus the new, minus the retracted.
         * Refused once per thing, at its first type tuple.
         */
        private void checkRetypedMembership(int i, String subject) {
            if (created.contains(subject) || isTemp(subject) || !view.isThing(subject) || !retyped.add(subject)) {
                return;
            }
            Set<String> classes = closure(localTypes.getOrDefault(subject, List.of()));
            if (!classes.contains(Core.CLASS) && !classes.contains(Core.PROPERTY)) {
                return;
            }
            int count = view.liveCount(subject, Core.MEMBER_OF)
                    + memberships.getOrDefault(subject, List.of()).size()
                    - retractions.getOrDefault(new StatementRef(subject, Core.MEMBER_OF), 0);
            if (count < 1) {
                refuse(i, "class or property " + nameOf(subject) + " needs one member_of");
            } else if (count > 1) {
                refuse(i, "class or property " + nameOf(subject) + " has more than one member_of");
            }
        }

        private void checkStatement(int i, Tuple t) {
            String subject = key(t.identity());
            String attribute = t.attribute().orElseThrow();
            Value value = t.value().orElseThrow();
            if (!exists(subject)) {
                refuse(i, "unknown thing " + subject);
                return;
            }
            if (attribute.equals(Core.TYPE)) {
                if (!isInstance(value, Core.CLASS)) {
                    refuse(i, "type of " + subject + " must be a ref to a Class");
                }
                return;
            }
            Set<String> classes = classesOf(subject);
            List<String> properties = view.propertiesNamed(attribute).stream()
                    .filter(p -> view.domainOf(p).map(classes::contains).orElse(true))
                    .toList();
            if (properties.isEmpty()) {
                refuse(i, "unknown property " + attribute + " for " + typeNames(subject));
                return;
            }
            if (properties.size() > 1) {
                refuse(i, "ambiguous property " + attribute + ": " + properties);
                return;
            }
            String property = properties.getFirst();
            Optional<String> range = view.rangeOf(property);
            if (range.isPresent() && !matches(value, range.get())) {
                String expected = LITERAL_NAMES.getOrDefault(range.get(), "a ref to an instance of " + nameOf(range.get()));
                refuse(i, attribute + " needs " + expected);
                return;
            }
            Optional<Integer> max = view.maxCountOf(property);
            if (max.isPresent()) {
                StatementRef slot = new StatementRef(subject, attribute);
                int count = added.merge(slot, 1, Integer::sum)
                        + (created.contains(subject) ? 0 : view.liveCount(subject, attribute))
                        - retractions.getOrDefault(slot, 0);
                if (count > max.get()) {
                    refuse(i, attribute + " of " + subject + " is over maxCount " + max.get());
                }
            }
        }

        private boolean matches(Value value, String range) {
            Class<? extends Value> literal = LITERALS.get(range);
            return literal != null ? literal.isInstance(value) : isInstance(value, range);
        }

        /** Whether {@code value} is a ref to an existing thing with {@code cls} among its classes. */
        private boolean isInstance(Value value, String cls) {
            return value instanceof Value.Ref(Identity target)
                    && exists(key(target))
                    && classesOf(key(target)).contains(cls);
        }

        private boolean exists(String thing) {
            return created.contains(thing) || (!isTemp(thing) && view.isThing(thing));
        }

        private Set<String> typesOf(String thing) {
            Set<String> types = new LinkedHashSet<>();
            if (!isTemp(thing)) {
                types.addAll(view.typesOf(thing));
            }
            types.addAll(localTypes.getOrDefault(thing, List.of()));
            return types;
        }

        /** The labels of the thing's types, each falling back to its id or temp name. */
        private String typeNames(String thing) {
            return String.join(", ", typesOf(thing).stream().map(this::nameOf).toList());
        }

        private String nameOf(String type) {
            Optional<String> label = isTemp(type) ? Optional.ofNullable(localLabels.get(type)) : view.labelOf(type);
            return label.orElse(type);
        }

        /** The thing's types and all their superclasses. */
        private Set<String> classesOf(String thing) {
            return closure(typesOf(thing));
        }

        private Set<String> closure(Collection<String> types) {
            Set<String> out = new LinkedHashSet<>();
            Deque<String> todo = new ArrayDeque<>(types);
            while (!todo.isEmpty()) {
                String c = todo.pop();
                if (out.add(c)) {
                    if (!isTemp(c)) {
                        todo.addAll(view.superClassesOf(c));
                    }
                    todo.addAll(localSuperClasses.getOrDefault(c, List.of()));
                }
            }
            return out;
        }

        private void refuse(int i, String reason) {
            refusals.add(new Refusal(i, reason));
        }
    }

    /** A thing's key: its stored id, or its temp name (which starts with {@code _:}). */
    private static String key(Identity identity) {
        return switch (identity) {
            case Temp t -> t.name();
            case Id id -> id.value();
        };
    }

    private static boolean isTemp(String key) {
        return key.startsWith("_:");
    }
}
