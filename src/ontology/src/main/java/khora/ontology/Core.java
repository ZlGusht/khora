package khora.ontology;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import khora.event.Action;
import khora.event.Actor;
import khora.event.Emitted;
import khora.event.Event;
import khora.event.EventId;
import khora.event.Identity.Temp;
import khora.event.Tuple;
import khora.event.Value;

/**
 * The core ontology: the classes and properties every khora holds, and the khora core system's own
 * entities as data, asserted by one seed event with a fixed id. A core thing's id is
 * {@code <seed id>/<n>}, where n is the index of the tuple that creates it, so the ids are the same
 * in every khora.
 *
 * <p>The classes: {@code Entity} is the root of the kernel, with {@code Principal} (and its
 * subclasses {@code Person} and {@code Agent}), {@code Surface} and {@code Event} under it. The
 * three actions are the events {@code Assertion}, {@code Query} and {@code Answer}. A
 * {@code Surface} is a {@code Datastore}, an {@code Interface} or a {@code Scope}, and a
 * {@code System} is a {@code Scope}. {@code Container} and {@code Component} are the C4 classes,
 * with no superclass; {@code part_of} links a Container to its System.
 *
 * <p>The instances: the scope {@link #CORE_SCOPE}, the system {@link #KHORA} and its eight
 * containers, each {@code part_of} Khora. A core thing may have more than one type.
 *
 * <p>The seed first creates every core thing, in the order of the constants below, then states
 * each one's {@code type}s, {@code label} and {@code member_of} {@link #CORE_SCOPE}, and its
 * {@code subClassOf}, {@code domain}, {@code range} and {@code part_of} where it has them. A core
 * thing's temp name is {@code _:<key>}; the key is its label, except for the container labelled
 * Scope, whose label the class Scope also has.
 */
public final class Core {

    /** The id of the seed event, the same in every khora. */
    public static final EventId SEED_ID = new EventId(UUID.fromString("00000000-0000-7000-8000-000000000000"));

    // Property names, as tuple attributes.
    public static final String TYPE = "type";
    public static final String SUB_CLASS_OF = "subClassOf";
    public static final String DOMAIN = "domain";
    public static final String RANGE = "range";
    public static final String MAX_COUNT = "maxCount";
    public static final String LABEL = "label";
    public static final String MEMBER_OF = "member_of";
    public static final String PART_OF = "part_of";

    // Thing ids, in seed order.
    public static final String CLASS = id(0);
    public static final String PROPERTY = id(1);
    public static final String DATATYPE = id(2);
    public static final String TEXT = id(3);
    public static final String NUMBER = id(4);
    public static final String INSTANT = id(5);
    public static final String ENTITY = id(6);
    public static final String SURFACE = id(7);
    public static final String SCOPE = id(8);
    public static final String SYSTEM = id(9);
    public static final String DATASTORE = id(10);
    public static final String INTERFACE = id(11);
    public static final String CONTAINER = id(12);
    public static final String COMPONENT = id(13);
    public static final String EVENT = id(14);
    public static final String ASSERTION = id(15);
    public static final String QUERY = id(16);
    public static final String ANSWER = id(17);
    public static final String PRINCIPAL = id(18);
    public static final String PERSON = id(19);
    public static final String AGENT = id(20);
    public static final String TYPE_PROPERTY = id(21);
    public static final String SUB_CLASS_OF_PROPERTY = id(22);
    public static final String DOMAIN_PROPERTY = id(23);
    public static final String RANGE_PROPERTY = id(24);
    public static final String MAX_COUNT_PROPERTY = id(25);
    public static final String LABEL_PROPERTY = id(26);
    public static final String MEMBER_OF_PROPERTY = id(27);
    public static final String PART_OF_PROPERTY = id(28);
    public static final String CORE_SCOPE = id(29);
    public static final String KHORA = id(30);
    public static final String KHORA_ENGINE = id(31);
    public static final String EVENT_LOG = id(32);
    public static final String GRAPH_DATASTORE = id(33);
    public static final String CLI = id(34);
    public static final String SDK = id(35);
    public static final String CORE_ONTOLOGY = id(36);
    public static final String SCOPE_CONTAINER = id(37);
    public static final String EXTERNAL_SOURCES = id(38);

    /** The temp key of the container labelled Scope; the class Scope has the key {@code Scope}. */
    private static final String SCOPE_CONTAINER_KEY = "Scope container";

    /** A statement of a core thing whose value is a ref to the core thing with the temp key {@code target}. */
    private record Link(String attribute, String target) {}

    /** A core thing: its temp key, its label, the keys of its types, and its links. */
    private record Thing(String key, String label, List<String> types, List<Link> links) {}

    /** Every core thing, in the order of the id constants. */
    private static final List<Thing> THINGS = List.of(
            cls("Class"),
            cls("Property"),
            cls("Datatype", SUB_CLASS_OF, "Class"),
            datatype("Text"),
            datatype("Number"),
            datatype("Instant"),
            cls("Entity"),
            cls("Surface", SUB_CLASS_OF, "Entity"),
            cls("Scope", SUB_CLASS_OF, "Surface"),
            cls("System", SUB_CLASS_OF, "Scope"),
            cls("Datastore", SUB_CLASS_OF, "Surface"),
            cls("Interface", SUB_CLASS_OF, "Surface"),
            cls("Container"),
            cls("Component"),
            cls("Event", SUB_CLASS_OF, "Entity"),
            cls("Assertion", SUB_CLASS_OF, "Event"),
            cls("Query", SUB_CLASS_OF, "Event"),
            cls("Answer", SUB_CLASS_OF, "Event"),
            cls("Principal", SUB_CLASS_OF, "Entity"),
            cls("Person", SUB_CLASS_OF, "Principal"),
            cls("Agent", SUB_CLASS_OF, "Principal"),
            property(TYPE, RANGE, "Class"),
            property(SUB_CLASS_OF, DOMAIN, "Class", RANGE, "Class"),
            property(DOMAIN, DOMAIN, "Property", RANGE, "Class"),
            property(RANGE, DOMAIN, "Property", RANGE, "Class"),
            property(MAX_COUNT, DOMAIN, "Property", RANGE, "Number"),
            property(LABEL, RANGE, "Text"),
            property(MEMBER_OF, RANGE, "Scope"),
            property(PART_OF, DOMAIN, "Container", RANGE, "System"),
            instance("Core", List.of("Scope")),
            instance("Khora", List.of("System")),
            container("Khora engine"),
            container("Event log", "Datastore"),
            container("Graph datastore", "Datastore"),
            container("CLI", "Interface"),
            container("SDK", "Interface"),
            container("Core ontology"),
            new Thing(SCOPE_CONTAINER_KEY, "Scope", List.of("Container"), List.of(new Link(PART_OF, "Khora"))),
            container("External sources"));

    private Core() {}

    /** The seed's tuples; the same list on every call. */
    public static List<Tuple> seedTuples() {
        List<Tuple> tuples = new ArrayList<>();
        for (Thing t : THINGS) {
            tuples.add(new Tuple(temp(t.key()), Optional.empty(), Optional.empty()));
        }
        for (Thing t : THINGS) {
            for (String type : t.types()) {
                tuples.add(statement(t.key(), TYPE, ref(type)));
            }
            tuples.add(statement(t.key(), LABEL, new Value.Text(t.label())));
            tuples.add(statement(t.key(), MEMBER_OF, ref("Core")));
            for (Link l : t.links()) {
                tuples.add(statement(t.key(), l.attribute(), ref(l.target())));
            }
        }
        return List.copyOf(tuples);
    }

    /** The seed event, emitted by {@code by}: an Assert of {@link #seedTuples()} with id {@link #SEED_ID}. */
    public static Event seed(Actor by) {
        return new Event(
                SEED_ID,
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                new Emitted(by, new Action.Assert(seedTuples())));
    }

    private static String id(int n) {
        return SEED_ID + "/" + n;
    }

    private static Thing cls(String label, String... links) {
        return new Thing(label, label, List.of("Class"), links(links));
    }

    private static Thing datatype(String label) {
        return new Thing(label, label, List.of("Datatype"), List.of());
    }

    private static Thing property(String label, String... links) {
        return new Thing(label, label, List.of("Property"), links(links));
    }

    private static Thing instance(String label, List<String> types) {
        return new Thing(label, label, types, List.of());
    }

    /** A container of the system Khora: typed Container and the {@code more} types, {@code part_of} Khora. */
    private static Thing container(String label, String... more) {
        List<String> types = new ArrayList<>(List.of("Container"));
        types.addAll(List.of(more));
        return new Thing(label, label, List.copyOf(types), List.of(new Link(PART_OF, "Khora")));
    }

    /** {@code attribute, target, attribute, target...} as links. */
    private static List<Link> links(String... pairs) {
        List<Link> out = new ArrayList<>();
        for (int i = 0; i < pairs.length; i += 2) {
            out.add(new Link(pairs[i], pairs[i + 1]));
        }
        return List.copyOf(out);
    }

    private static Temp temp(String key) {
        return new Temp("_:" + key);
    }

    private static Value ref(String key) {
        return new Value.Ref(temp(key));
    }

    private static Tuple statement(String key, String attribute, Value v) {
        return new Tuple(temp(key), Optional.of(attribute), Optional.of(v));
    }
}
