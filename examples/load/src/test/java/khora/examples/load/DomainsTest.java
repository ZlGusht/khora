package khora.examples.load;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import khora.engine.Engine;
import khora.event.Actor;
import khora.event.Identity.Id;
import khora.event.Value;
import khora.event.Value.InstantValue;
import khora.event.Value.Number;
import khora.event.Value.Ref;
import khora.event.Value.Text;
import khora.graph.Graph;
import khora.graph.GraphSurface;
import khora.log.file.FileEventLog;
import khora.ontology.CoreOntologySurface;
import khora.sdk.Khora;
import khora.sdk.Receipt;
import khora.sdk.RefusedException;
import khora.sdk.Tuples;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The four domain ontologies load into one log, and a checked system accepts a record of each shape. */
class DomainsTest {

    private static final Path ROOT = Path.of("").toAbsolutePath().getParent().getParent();
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-26T09:00:00Z"), ZoneOffset.UTC);
    private static final Instant AT = Instant.parse("2026-12-26T08:00:00Z");

    @TempDir
    Path dir;

    private Path log;
    private Engine engine;
    private Graph graph;
    private GraphSurface surface;

    @BeforeEach
    void loaded() {
        log = dir.resolve("events.jsonl");
        Domains.load(ROOT, log, CLOCK);
        FileEventLog file = new FileEventLog(log);
        engine = new Engine(file, CLOCK);
        CoreOntologySurface core = new CoreOntologySurface(engine, new Actor("khora:ontology", Optional.empty()));
        engine.register(core, engine.lastPosition() + 1);
        core.ensureSeeded(file);
        graph = new Graph();
        surface = new GraphSurface(graph, engine, new Actor("khora:graph", Optional.empty()));
        engine.register(surface, 1);
    }

    private Khora system(String name, String scopeLabel) {
        String scope = graph.scopeNamed(scopeLabel).orElseThrow();
        Khora k = Khora.forSystem(engine, name, CLOCK, graph, surface::appliedPosition, graph, scope);
        engine.register(k, engine.lastPosition() + 1);
        return k;
    }

    private String cls(String label, String scopeLabel) {
        return Domains.classIn(graph, label, graph.scopeNamed(scopeLabel).orElseThrow());
    }

    private static Value type(String classId) {
        return new Ref(new Id(classId));
    }

    private static Value text(String s) {
        return new Text(s);
    }

    private static Value num(long n) {
        return new Number(BigDecimal.valueOf(n));
    }

    @Test
    void allFiveDomainsLoad() {
        for (String scope : List.of("Nutrition", "Fitness", "Sleep", "Workshop", "Mountains")) {
            assertTrue(graph.scopeNamed(scope).isPresent(), scope);
        }
    }

    @Test
    void sessionIsInTwoScopes() {
        assertNotEquals(cls("Session", "Fitness"), cls("Session", "Sleep"));
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> graph.classNamed("Session"));
        assertTrue(e.getMessage().contains("ambiguous class label Session"), e.getMessage());
        assertThrows(IllegalStateException.class, () -> cls("Session", "Workshop"));
    }

    @Test
    void oneRecordPerDomainIsAccepted() {
        Khora nutrition = system("nutrition", "Nutrition");
        Tuples m = new Tuples().create("_:meal").set("_:meal", "type", type(cls("Meal", "Nutrition")))
                .set("_:meal", "eaten_at", new InstantValue(AT)).set("_:meal", "grams", num(100));
        Receipt meal = nutrition.assertTuples(m.build(), Optional.of(AT));

        Khora fitness = system("fitness", "Fitness");
        Tuples f = new Tuples()
                .create("_:ex").set("_:ex", "type", type(cls("Exercise", "Fitness"))).set("_:ex", "label", text("Squat"))
                .create("_:w").set("_:w", "type", type(cls("Workout", "Fitness")))
                .set("_:w", "started_at", new InstantValue(AT))
                .set("_:w", "after_meal", new Ref(new Id(meal.id() + "/0")))
                .create("_:s").set("_:s", "type", type(cls("Set", "Fitness")))
                .set("_:s", "of_exercise", new Ref(new khora.event.Identity.Temp("_:ex")))
                .set("_:s", "in_workout", new Ref(new khora.event.Identity.Temp("_:w")))
                .set("_:s", "reps", num(5)).set("_:s", "weight_kg", num(100));
        fitness.assertTuples(f.build(), Optional.of(AT));

        Khora sleep = system("sleep", "Sleep");
        Tuples s = new Tuples()
                .create("_:n").set("_:n", "type", type(cls("Night", "Sleep")))
                .set("_:n", "went_to_bed_at", new InstantValue(AT))
                .create("_:p").set("_:p", "type", type(cls("Phase", "Sleep")))
                .set("_:p", "in_night", new Ref(new khora.event.Identity.Temp("_:n")))
                .set("_:p", "phase_kind", text("deep")).set("_:p", "minutes", num(90));
        sleep.assertTuples(s.build(), Optional.of(AT));

        Khora workshop = system("workshop", "Workshop");
        Tuples w = new Tuples()
                .create("_:mat").set("_:mat", "type", type(cls("Material", "Workshop"))).set("_:mat", "label", text("Oak"))
                .create("_:pr").set("_:pr", "type", type(cls("Project", "Workshop")))
                .set("_:pr", "ordered_at", new InstantValue(AT))
                .create("_:c").set("_:c", "type", type(cls("Cabinet", "Workshop")))
                .set("_:c", "in_project", new Ref(new khora.event.Identity.Temp("_:pr")))
                .create("_:part").set("_:part", "type", type(cls("Part", "Workshop")))
                .set("_:part", "in_furniture", new Ref(new khora.event.Identity.Temp("_:c")))
                .set("_:part", "of_material", new Ref(new khora.event.Identity.Temp("_:mat")))
                .set("_:part", "width_mm", num(400)).set("_:part", "height_mm", num(700)).set("_:part", "cost_eur", num(12));
        workshop.assertTuples(w.build(), Optional.of(AT));
    }

    @Test
    void mountainsLoadsInItsScope() {
        String scope = graph.scopeNamed("Mountains").orElseThrow();
        for (String label : List.of("Route", "HikingRoute", "TrekkingRoute", "MtbRoute", "DownhillRoute", "Mountain",
                "Platform", "Bike", "HardtailBike", "FullSuspensionBike", "DownhillBike", "GravelBike", "EBike",
                "Vehicle", "Suv", "Pickup", "Jeep", "Backpack", "Item", "Outing", "Track", "TrackPoint")) {
            Domains.classIn(graph, label, scope);
        }
        assertSubclass("DownhillRoute", "MtbRoute");
        assertSubclass("MtbRoute", "Route");
        assertSubclass("DownhillBike", "FullSuspensionBike");
        assertSubclass("FullSuspensionBike", "Bike");
        assertSubclass("Suv", "Vehicle");
        assertSubclass("Pickup", "Vehicle");
        assertSubclass("Jeep", "Vehicle");
    }

    private void assertSubclass(String child, String parent) {
        assertTrue(graph.superClassesOf(cls(child, "Mountains")).contains(cls(parent, "Mountains")),
                child + " under " + parent);
        assertNotEquals(cls(child, "Mountains"), cls(parent, "Mountains"));
    }

    @Test
    void outingAfterNightRefersToSleep() {
        String outing = cls("Outing", "Mountains");
        String property = graph.propertiesNamed("after_night").stream()
                .filter(p -> graph.domainOf(p).filter(outing::equals).isPresent())
                .findFirst().orElseThrow();
        assertEquals(cls("Night", "Sleep"), graph.rangeOf(property).orElseThrow());
    }

    @Test
    void aBadValueIsRefused() {
        Khora sleep = system("sleep", "Sleep");
        Tuples t = new Tuples()
                .create("_:p").set("_:p", "type", type(cls("Phase", "Sleep"))).set("_:p", "minutes", text("ninety"));
        assertThrows(RefusedException.class, () -> sleep.assertTuples(t.build(), Optional.of(AT)));
    }
}
