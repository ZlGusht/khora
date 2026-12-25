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
 * The core ontology: the classes and properties every khora holds, asserted by one seed event with a
 * fixed id. A core thing's id is {@code <seed id>/<n>}, where n is the index of the tuple that
 * creates it, so the ids are the same in every khora.
 *
 * <p>The seed first creates every core thing, in the order of the constants below, then states
 * each one's {@code type}, {@code label} and {@code member_of} {@link #CORE_SCOPE}, and its
 * {@code subClassOf}, {@code domain} and {@code range} where it has them.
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

    // Thing ids, in seed order.
    public static final String CLASS = id(0);
    public static final String PROPERTY = id(1);
    public static final String DATATYPE = id(2);
    public static final String TEXT = id(3);
    public static final String NUMBER = id(4);
    public static final String INSTANT = id(5);
    public static final String SCOPE = id(6);
    public static final String SYSTEM = id(7);
    public static final String CONTAINER = id(8);
    public static final String COMPONENT = id(9);
    public static final String SURFACE = id(10);
    public static final String DATASTORE = id(11);
    public static final String EVENT = id(12);
    public static final String ACTOR = id(13);
    public static final String PERSON = id(14);
    public static final String AGENT = id(15);
    public static final String TYPE_PROPERTY = id(16);
    public static final String SUB_CLASS_OF_PROPERTY = id(17);
    public static final String DOMAIN_PROPERTY = id(18);
    public static final String RANGE_PROPERTY = id(19);
    public static final String MAX_COUNT_PROPERTY = id(20);
    public static final String LABEL_PROPERTY = id(21);
    public static final String MEMBER_OF_PROPERTY = id(22);
    public static final String CORE_SCOPE = id(23);

    /** A statement of a core thing whose value is a ref to the core thing labelled {@code target}. */
    private record Link(String attribute, String target) {}

    /** A core thing: its label (also its temp name in the seed), the label of its type, and its links. */
    private record Thing(String label, String type, List<Link> links) {}

    /** Every core thing, in the order of the id constants. */
    private static final List<Thing> THINGS = List.of(
            cls("Class"),
            cls("Property"),
            cls("Datatype", SUB_CLASS_OF, "Class"),
            datatype("Text"),
            datatype("Number"),
            datatype("Instant"),
            cls("Scope", SUB_CLASS_OF, "Surface"),
            cls("System"),
            cls("Container"),
            cls("Component"),
            cls("Surface"),
            cls("Datastore", SUB_CLASS_OF, "Surface"),
            cls("Event"),
            cls("Actor"),
            cls("Person", SUB_CLASS_OF, "Actor"),
            cls("Agent", SUB_CLASS_OF, "Actor"),
            property(TYPE, RANGE, "Class"),
            property(SUB_CLASS_OF, DOMAIN, "Class", RANGE, "Class"),
            property(DOMAIN, DOMAIN, "Property", RANGE, "Class"),
            property(RANGE, DOMAIN, "Property", RANGE, "Class"),
            property(MAX_COUNT, DOMAIN, "Property", RANGE, "Number"),
            property(LABEL, RANGE, "Text"),
            property(MEMBER_OF, RANGE, "Scope"),
            new Thing("Core", "Scope", List.of()));

    private Core() {}

    /** The seed's tuples; the same list on every call. */
    public static List<Tuple> seedTuples() {
        List<Tuple> tuples = new ArrayList<>();
        for (Thing t : THINGS) {
            tuples.add(new Tuple(temp(t.label()), Optional.empty(), Optional.empty()));
        }
        for (Thing t : THINGS) {
            tuples.add(statement(t.label(), TYPE, ref(t.type())));
            tuples.add(statement(t.label(), LABEL, new Value.Text(t.label())));
            tuples.add(statement(t.label(), MEMBER_OF, ref("Core")));
            for (Link l : t.links()) {
                tuples.add(statement(t.label(), l.attribute(), ref(l.target())));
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
        return new Thing(label, "Class", links(links));
    }

    private static Thing datatype(String label) {
        return new Thing(label, "Datatype", List.of());
    }

    private static Thing property(String label, String... links) {
        return new Thing(label, "Property", links(links));
    }

    /** {@code attribute, target, attribute, target...} as links. */
    private static List<Link> links(String... pairs) {
        List<Link> out = new ArrayList<>();
        for (int i = 0; i < pairs.length; i += 2) {
            out.add(new Link(pairs[i], pairs[i + 1]));
        }
        return List.copyOf(out);
    }

    private static Temp temp(String label) {
        return new Temp("_:" + label);
    }

    private static Value ref(String label) {
        return new Value.Ref(temp(label));
    }

    private static Tuple statement(String label, String attribute, Value v) {
        return new Tuple(temp(label), Optional.of(attribute), Optional.of(v));
    }
}
