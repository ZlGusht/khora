package khora.examples.load;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import khora.engine.Delivery;
import khora.engine.Engine;
import khora.engine.LoggedEvent;
import khora.engine.Surface;
import khora.event.Action;
import khora.event.Actor;
import khora.event.Identity.Id;
import khora.event.Identity.Temp;
import khora.event.Tuple;
import khora.event.Value;
import khora.event.Value.InstantValue;
import khora.event.Value.Number;
import khora.event.Value.Ref;
import khora.event.Value.Text;
import khora.graph.Graph;
import khora.graph.GraphSurface;
import khora.log.file.FileEventLog;
import khora.ontology.CoreOntologySurface;
import khora.sdk.Draft;
import khora.sdk.Khora;
import khora.sdk.Receipt;
import khora.sdk.Tuples;

/**
 * Writes a deterministic mix of records through four checked systems into a file log: per ten
 * records Sleep, Nutrition, Sleep, Fitness, Sleep, Nutrition, Sleep, Fitness, Sleep, Workshop.
 * One record is one assert, or with a batch above 1 one draft of an {@code assertAll} group. The graph is never queried while writing.
 */
public final class Generator {

    /** What one {@link #write} call left in the log. */
    public record Written(int records, long events, long statements, boolean stoppedAtLimit, Duration took) {}

    private static final String ORDER = "SNSFSNSFSW";
    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");
    private static final String[] EXERCISES = {"Squat", "Deadlift", "Bench press", "Overhead press", "Row",
            "Pull-up", "Lunge", "Dip", "Curl", "Plank"};
    private static final String[] MATERIALS = {"Oak", "Pine", "Birch", "Plywood", "Walnut"};
    private static final String[] PHASES = {"light", "deep", "rem", "awake"};

    private final Graph graph;
    private final GraphSurface surface;
    private final Khora nutrition;
    private final Khora fitness;
    private final Khora sleep;
    private final Khora workshop;
    private final Random random = new Random(42);

    private final Value meal;
    private final Value product;
    private final Value workout;
    private final Value set;
    private final Value night;
    private final Value phase;
    private final Value project;
    private final Value cabinet;
    private final Value part;
    private final List<Value> exercises;
    private final List<Value> materials;

    private int counter;
    private int workouts;
    private String latestMeal;

    /** Counts the statement tuples of every assert it is delivered. */
    private static final class StatementCounter implements Surface {
        long statements;

        @Override
        public void receive(LoggedEvent e, Delivery d) {
            if (e.event().body().action() instanceof Action.Assert a) {
                for (Tuple t : a.tuples()) {
                    if (t.attribute().isPresent()) {
                        statements++;
                    }
                }
            }
        }
    }

    private final StatementCounter counted = new StatementCounter();

    private Generator(Graph graph, GraphSurface surface, Khora nutrition, Khora fitness, Khora sleep,
            Khora workshop) {
        Graph g = graph;
        this.graph = graph;
        this.surface = surface;
        this.nutrition = nutrition;
        this.fitness = fitness;
        this.sleep = sleep;
        this.workshop = workshop;
        String ns = g.scopeNamed("Nutrition").orElseThrow();
        String fs = g.scopeNamed("Fitness").orElseThrow();
        String ss = g.scopeNamed("Sleep").orElseThrow();
        String ws = g.scopeNamed("Workshop").orElseThrow();
        meal = cls(g, "Meal", ns);
        product = cls(g, "Product", ns);
        workout = cls(g, "Workout", fs);
        set = cls(g, "Set", fs);
        night = cls(g, "Night", ss);
        phase = cls(g, "Phase", ss);
        project = cls(g, "Project", ws);
        cabinet = cls(g, "Cabinet", ws);
        part = cls(g, "Part", ws);

        Tuples ex = new Tuples();
        for (int i = 0; i < EXERCISES.length; i++) {
            ex.create("_:e" + i).set("_:e" + i, "type", cls(g, "Exercise", fs))
                    .set("_:e" + i, "label", new Text(EXERCISES[i]));
        }
        this.exercises = created(fitness.assertTuples(ex.build(), Optional.of(START)), ex.build(), EXERCISES.length, "_:e");
        Tuples mat = new Tuples();
        for (int i = 0; i < MATERIALS.length; i++) {
            mat.create("_:m" + i).set("_:m" + i, "type", cls(g, "Material", ws))
                    .set("_:m" + i, "label", new Text(MATERIALS[i]));
        }
        this.materials = created(workshop.assertTuples(mat.build(), Optional.of(START)), mat.build(), MATERIALS.length, "_:m");
    }

    /** Refs to the things the assert created, in order of their temp names {@code prefix0..}. */
    private static List<Value> created(Receipt r, List<Tuple> tuples, int n, String prefix) {
        Value[] out = new Value[n];
        for (int i = 0; i < tuples.size(); i++) {
            Tuple t = tuples.get(i);
            if (t.attribute().isEmpty()) {
                String name = ((Temp) t.identity()).name();
                out[Integer.parseInt(name.substring(prefix.length()))] = new Ref(new Id(r.id() + "/" + i));
            }
        }
        return List.of(out);
    }

    private static Value cls(Graph g, String label, String scope) {
        return new Ref(new Id(Domains.classIn(g, label, scope)));
    }

    /**
     * Loads the ontologies into the empty log, then opens the engine, the graph and the four
     * checked systems, and creates the 10 exercises and 5 materials.
     */
    public static Generator open(Path repoRoot, Path log, Clock clock) {
        Domains.load(repoRoot, log, clock);
        FileEventLog file = new FileEventLog(log);
        Engine engine = new Engine(file, clock);
        CoreOntologySurface core = new CoreOntologySurface(engine, new Actor("khora:ontology", Optional.empty()));
        engine.register(core, engine.lastPosition() + 1);
        core.ensureSeeded(file);
        Graph graph = new Graph();
        GraphSurface surface = new GraphSurface(graph, engine, new Actor("khora:graph", Optional.empty()));
        engine.register(surface, 1);
        Khora n = system(engine, clock, graph, surface, "nutrition", "Nutrition");
        Khora f = system(engine, clock, graph, surface, "fitness", "Fitness");
        Khora s = system(engine, clock, graph, surface, "sleep", "Sleep");
        Khora w = system(engine, clock, graph, surface, "workshop", "Workshop");
        Generator gen = new Generator(graph, surface, n, f, s, w);
        engine.register(gen.counted, engine.lastPosition() + 1);
        return gen;
    }

    private static Khora system(Engine engine, Clock clock, Graph graph, GraphSurface surface, String name,
            String scopeLabel) {
        String scope = graph.scopeNamed(scopeLabel).orElseThrow();
        Khora k = Khora.forSystem(engine, name, clock, graph, surface::appliedPosition, graph, scope);
        engine.register(k, engine.lastPosition() + 1);
        return k;
    }

    public Graph graph() {
        return graph;
    }

    public GraphSurface surface() {
        return surface;
    }

    /** Writes up to {@code records} more records, one assert each: {@link #write(int, Duration, int)} with batch 1. */
    public Written write(int records, Duration limit) {
        return write(records, limit, 1);
    }

    /**
     * Writes up to {@code records} more records, stopping early when {@code limit} of wall time is
     * used up (checked before each record, or before each group when {@code batch > 1}). The counter and the
     * latest meal carry over between calls.
     *
     * <p>With {@code batch > 1} the records go in groups of up to {@code batch} through {@code assertAll}: a
     * group is split by domain, each domain's records in order, and the four domains are called in the order
     * Sleep, Nutrition, Fitness, Workshop. A thing made in one draft cannot be referred to by another draft of
     * the group, so {@code after_meal} points to the latest meal of an earlier group, and a workout of the first
     * group gets none. Within a group the log order therefore differs from the record order.
     */
    public Written write(int records, Duration limit, int batch) {
        if (batch < 1) {
            throw new IllegalArgumentException("batch must be at least 1: " + batch);
        }
        long start = System.nanoTime();
        long statementsBefore = counted.statements;
        int done = 0;
        boolean stopped = false;
        while (done < records) {
            if (System.nanoTime() - start >= limit.toNanos()) {
                stopped = true;
                break;
            }
            if (batch == 1) {
                writeOne();
                done++;
            } else {
                int n = Math.min(batch, records - done);
                writeGroup(n);
                done += n;
            }
        }
        return new Written(done, done, counted.statements - statementsBefore, stopped,
                Duration.ofNanos(System.nanoTime() - start));
    }

    private void writeOne() {
        Instant at = START.plusSeconds(60L * counter);
        char kind = ORDER.charAt(counter % ORDER.length());
        Tuples t;
        Khora k;
        switch (kind) {
            case 'S' -> { t = night(at); k = sleep; }
            case 'N' -> { t = meal(at); k = nutrition; }
            case 'F' -> { t = workout(at); k = fitness; }
            default -> { t = projectRecord(at); k = workshop; }
        }
        Receipt r = k.assertTuples(t.build(), Optional.of(at));
        if (kind == 'N') {
            latestMeal = r.id() + "/0";
        }
        counter++;
    }

    private void writeGroup(int n) {
        String groupLatestMeal = latestMeal;
        List<Draft> sleepDrafts = new ArrayList<>();
        List<Draft> nutritionDrafts = new ArrayList<>();
        List<Draft> fitnessDrafts = new ArrayList<>();
        List<Draft> workshopDrafts = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Instant at = START.plusSeconds(60L * counter);
            char kind = ORDER.charAt(counter % ORDER.length());
            switch (kind) {
                case 'S' -> sleepDrafts.add(new Draft(night(at).build(), Optional.of(at)));
                case 'N' -> nutritionDrafts.add(new Draft(meal(at).build(), Optional.of(at)));
                case 'F' -> fitnessDrafts.add(new Draft(workout(at).build(), Optional.of(at)));
                default -> workshopDrafts.add(new Draft(projectRecord(at).build(), Optional.of(at)));
            }
            counter++;
        }
        // the workouts above read latestMeal, which is only updated here: a meal of this group is out of reach
        sleep.assertAll(sleepDrafts);
        List<Receipt> meals = nutrition.assertAll(nutritionDrafts);
        fitness.assertAll(fitnessDrafts);
        workshop.assertAll(workshopDrafts);
        if (!meals.isEmpty()) {
            latestMeal = meals.get(meals.size() - 1).id() + "/0";
        } else {
            latestMeal = groupLatestMeal;
        }
    }

    private Tuples meal(Instant at) {
        return new Tuples()
                .create("_:meal").set("_:meal", "type", meal)
                .set("_:meal", "eaten_at", new InstantValue(at))
                .set("_:meal", "grams", num(50 + random.nextInt(600)))
                .create("_:p").set("_:p", "type", product).set("_:p", "label", new Text("Product " + counter))
                .set("_:meal", "contains", new Ref(new Temp("_:p")));
    }

    private Tuples workout(Instant at) {
        workouts++;
        Tuples t = new Tuples().create("_:w").set("_:w", "type", workout)
                .set("_:w", "started_at", new InstantValue(at));
        if (workouts % 2 == 0 && latestMeal != null) {
            t.set("_:w", "after_meal", new Ref(new Id(latestMeal)));
        }
        for (int i = 0; i < 3; i++) {
            String s = "_:s" + i;
            t.create(s).set(s, "type", set)
                    .set(s, "of_exercise", exercises.get(random.nextInt(exercises.size())))
                    .set(s, "in_workout", new Ref(new Temp("_:w")))
                    .set(s, "reps", num(1 + random.nextInt(12)))
                    .set(s, "weight_kg", num(10 + random.nextInt(150)));
        }
        return t;
    }

    private Tuples night(Instant at) {
        Tuples t = new Tuples().create("_:n").set("_:n", "type", night)
                .set("_:n", "went_to_bed_at", new InstantValue(at));
        for (int i = 0; i < 4; i++) {
            String p = "_:p" + i;
            t.create(p).set(p, "type", phase).set(p, "in_night", new Ref(new Temp("_:n")))
                    .set(p, "phase_kind", new Text(PHASES[i])).set(p, "minutes", num(10 + random.nextInt(120)));
        }
        return t;
    }

    private Tuples projectRecord(Instant at) {
        Tuples t = new Tuples().create("_:pr").set("_:pr", "type", project)
                .set("_:pr", "ordered_at", new InstantValue(at))
                .create("_:c").set("_:c", "type", cabinet).set("_:c", "in_project", new Ref(new Temp("_:pr")));
        for (int i = 0; i < 6; i++) {
            String p = "_:part" + i;
            t.create(p).set(p, "type", part).set(p, "in_furniture", new Ref(new Temp("_:c")))
                    .set(p, "of_material", materials.get(random.nextInt(materials.size())))
                    .set(p, "width_mm", num(100 + random.nextInt(900)))
                    .set(p, "height_mm", num(100 + random.nextInt(1900)))
                    .set(p, "cost_eur", num(2 + random.nextInt(60)));
        }
        return t;
    }

    private static Value num(long n) {
        return new Number(BigDecimal.valueOf(n));
    }
}
