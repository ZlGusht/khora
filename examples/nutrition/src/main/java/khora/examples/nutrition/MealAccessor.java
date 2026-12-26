package khora.examples.nutrition;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Optional;
import khora.engine.Engine;
import khora.event.Actor;
import khora.event.Query;
import khora.event.Result;
import khora.examples.nutrition.types.Meal;
import khora.examples.nutrition.types.Product;
import khora.examples.nutrition.types.Types;
import khora.graph.Graph;
import khora.graph.GraphSurface;
import khora.log.file.FileEventLog;
import khora.ontology.CoreOntologySurface;
import khora.sdk.Khora;
import khora.sdk.Receipt;
import khora.sdk.Tuples;

/**
 * The Meal accessor: the Nutrition system's surface. It records meals through the generated types
 * and lists a day's meals, as the actor {@code system:nutrition}, in the scope {@code Nutrition}.
 * Every assert is checked against the stored ontology, so the Nutrition ontology must be loaded.
 */
public final class MealAccessor {

    private static final Actor GRAPH = new Actor("khora:graph", Optional.empty());
    private static final Actor ONTOLOGY = new Actor("khora:ontology", Optional.empty());

    /** The meal's temp name; its create is the first tuple, so the meal is {@code <event id>/0}. */
    private static final String MEAL = "_:meal";

    private final Khora khora;
    private final Types types;
    private final String scope;
    private final ZoneId zone;

    /** The position of this accessor's last assert, so a later read sees it; 0 before any. */
    private long written;

    /**
     * An accessor on {@code engine}, checking against {@code graph}, which {@code surface} keeps up
     * to date. It registers its handle on the engine.
     *
     * @throws IllegalStateException when the graph holds no single scope {@code Nutrition} or class
     *     {@code Meal} or {@code Product}
     */
    public MealAccessor(Engine engine, Graph graph, GraphSurface surface, Clock clock) {
        this.scope = graph.scopeNamed("Nutrition").orElseThrow(
                () -> new IllegalStateException("no scope Nutrition; load examples/nutrition/ontology.json first"));
        this.types = Types.bind(graph);
        this.zone = clock.getZone();
        this.khora = Khora.forSystem(engine, "nutrition", clock, graph, surface::appliedPosition, graph, scope);
        engine.register(khora, engine.lastPosition() + 1);
    }

    /**
     * Opens the file log, seeds an empty one, catches a fresh graph up and returns an accessor on it.
     *
     * @throws IllegalStateException when the log does not start with the core seed (Disposable log),
     *     or the Nutrition ontology is not loaded
     */
    public static MealAccessor open(Path log, Clock clock) {
        return open(new FileEventLog(log), clock);
    }

    /** As {@link #open(Path, Clock)}, on a log file already opened. */
    public static MealAccessor open(FileEventLog file, Clock clock) {
        Engine engine = new Engine(file, clock);
        CoreOntologySurface core = new CoreOntologySurface(engine, ONTOLOGY);
        engine.register(core, engine.lastPosition() + 1);
        core.ensureSeeded(file);
        Graph graph = new Graph();
        GraphSurface surface = new GraphSurface(graph, engine, GRAPH);
        engine.register(surface, 1);
        return new MealAccessor(engine, graph, surface, clock);
    }

    /**
     * Records a meal of {@code grams} of the new product labelled {@code product}, eaten at {@code eatenAt}.
     *
     * @throws khora.sdk.RefusedException when the ontology refuses it; nothing is logged then
     */
    public Receipt record(String product, BigDecimal grams, Instant eatenAt) {
        Tuples t = new Tuples();
        Meal meal = Meal.create(t, MEAL, types).eatenAt(eatenAt).grams(grams);
        meal.contains(Product.create(t, "_:product", types).label(product));
        Receipt r = khora.assertTuples(t.build(), Optional.of(eatenAt));
        written = r.position();
        return r;
    }

    /** The id of the meal {@link #record} made in the event of {@code r}. */
    public static String mealId(Receipt r) {
        return r.id() + "/0";
    }

    /** The meals of the scope Nutrition eaten on {@code day}, in the clock's time zone. */
    public Result meals(LocalDate day) {
        Instant from = day.atStartOfDay(zone).toInstant();
        Instant to = day.plusDays(1).atStartOfDay(zone).toInstant();
        return khora.query(new Query.ByType(types.meal(), Optional.of(scope), Optional.of("eaten_at"),
                Optional.of(from), Optional.of(to)), written);
    }
}
