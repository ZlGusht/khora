package khora.examples.load;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
 * Writes a deterministic mix of records through five checked systems into a file log: per twelve
 * records Sleep, Nutrition, Sleep, Fitness, Mountains, Sleep, Nutrition, Sleep, Fitness, Sleep, Workshop, Mountains.
 * One record is one assert, or with a batch above 1 one draft of an {@code assertAll} group. The graph is never queried while writing.
 *
 * <p>A Mountains record is one Outing on a random catalog route. The generator, not the system, keeps the gear
 * rules: an MTB or downhill route gets a bike (on a downhill route one with at least 160 mm of travel); a hiking or
 * trekking route gets a backpack with items packed greedily in catalog order from a random start, stopping at the
 * first item that does not fit, so the packed volume stays within {@code capacity_l} (and may be nothing); every
 * outing gets a vehicle, one with {@code four_by_four} yes and at least 200 mm of clearance on a {@code 4x4 only}
 * route, and one with a bike slot when there is a bike. Every second outing is tracked: its Track and
 * {@code trackPoints} TrackPoints go in its draft. Every tenth tracked outing also creates an own Route (source Own,
 * {@code from_track} its track, the class and mountain of its route) in the same draft; own routes do not join the
 * catalog that later outings pick from, which keeps the pick simple and deterministic.
 */
public final class Generator {

    /** What one {@link #write} call left in the log. */
    public record Written(int records, long events, long statements, boolean stoppedAtLimit, Duration took) {}

    private static final String ORDER = "SNSFMSNSFSWM";
    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");
    private static final String[] EXERCISES = {"Squat", "Deadlift", "Bench press", "Overhead press", "Row",
            "Pull-up", "Lunge", "Dip", "Curl", "Plank"};
    private static final String[] MATERIALS = {"Oak", "Pine", "Birch", "Plywood", "Walnut"};
    private static final String[] PHASES = {"light", "deep", "rem", "awake"};

    /** The track points of a tracked outing when none is given. */
    public static final int DEFAULT_TRACK_POINTS = 20;

    private static final String[] MOUNTAINS = {"Rila", "Pirin", "Vitosha", "Stara Planina", "Rhodopes"};
    /** Latitude and longitude near the middle of each mountain, where its track points start. */
    private static final String[][] MOUNTAIN_AT = {{"42.18", "23.58"}, {"41.77", "23.40"}, {"42.56", "23.28"},
            {"42.72", "24.92"}, {"41.62", "24.70"}};
    private static final String[] PLATFORMS = {"Strava", "Komoot", "Wikiloc", "AllTrails", "Outdooractive", "Own"};
    private static final int OWN = 5;
    private static final String[] ROUTE_CLASSES = {"HikingRoute", "TrekkingRoute", "MtbRoute", "DownhillRoute"};
    private static final String[] ROUTE_WORDS = {"hike", "trek", "MTB trail", "downhill"};
    private static final String[] DIFFICULTIES = {"easy", "moderate", "hard"};

    private record BikeSpec(String cls, String label, int travelMm, String weightKg, String wheelInch) {}

    private record VehicleSpec(String cls, String label, int seats, String fourByFour, int clearanceMm,
            int bikeSlots) {}

    private record GearSpec(String label, String size, String weightKg) {}

    private static final BikeSpec[] BIKES = {
            new BikeSpec("HardtailBike", "Hardtail XC", 100, "10.5", "29"),
            new BikeSpec("HardtailBike", "Hardtail Trail", 130, "12.4", "29"),
            new BikeSpec("FullSuspensionBike", "Trail 140", 140, "13.8", "29"),
            new BikeSpec("FullSuspensionBike", "Enduro 170", 170, "15.2", "29"),
            new BikeSpec("DownhillBike", "Downhill 200", 200, "16.9", "27.5"),
            new BikeSpec("DownhillBike", "Downhill Mullet 190", 190, "17.3", "29"),
            new BikeSpec("GravelBike", "Gravel Rigid", 0, "9.2", "28"),
            new BikeSpec("GravelBike", "Gravel Suspension", 40, "9.9", "28"),
            new BikeSpec("EBike", "E-Trail 150", 150, "22.5", "29"),
            new BikeSpec("EBike", "E-Enduro 170", 170, "24.8", "27.5")};
    private static final VehicleSpec[] VEHICLES = {
            new VehicleSpec("Suv", "City SUV", 5, "no", 170, 2),
            new VehicleSpec("Suv", "SUV 4x4", 5, "yes", 210, 2),
            new VehicleSpec("Suv", "Compact SUV", 5, "no", 180, 0),
            new VehicleSpec("Pickup", "Double cab pickup", 5, "yes", 230, 4),
            new VehicleSpec("Pickup", "Single cab pickup", 2, "yes", 220, 3),
            new VehicleSpec("Jeep", "Short jeep", 4, "yes", 250, 0),
            new VehicleSpec("Jeep", "Long jeep", 5, "yes", 240, 2),
            new VehicleSpec("Jeep", "Old jeep", 4, "yes", 190, 1)};
    private static final GearSpec[] BACKPACKS = {
            new GearSpec("Daypack 10", "10", "0.4"), new GearSpec("Daypack 20", "20", "0.7"),
            new GearSpec("Hiking 30", "30", "1.1"), new GearSpec("Hiking 40", "40", "1.4"),
            new GearSpec("Trekking 55", "55", "1.9"), new GearSpec("Expedition 70", "70", "2.4")};
    private static final GearSpec[] ITEMS = {
            new GearSpec("Tent", "12", "2.2"), new GearSpec("Sleeping bag", "8", "1.3"),
            new GearSpec("Headlamp", "0.3", "0.1"), new GearSpec("Water", "2", "2"),
            new GearSpec("First-aid kit", "1", "0.4"), new GearSpec("Rain jacket", "2", "0.4"),
            new GearSpec("Stove", "1.5", "0.6"), new GearSpec("Food", "4", "1.8"),
            new GearSpec("Map", "0.2", "0.1"), new GearSpec("Power bank", "0.3", "0.3"),
            new GearSpec("Helmet", "6", "0.4"), new GearSpec("Spare tube", "0.5", "0.2")};

    /** A catalog route and what an own route made from an outing on it copies. */
    private record CatalogRoute(Value ref, int kind, int mountain, String access, int distanceKm, int ascentM,
            String difficulty) {}

    private final Graph graph;
    private final GraphSurface surface;
    private final Khora nutrition;
    private final Khora fitness;
    private final Khora sleep;
    private final Khora workshop;
    private final Khora mountains;
    private final int trackPoints;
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

    private final Value outing;
    private final Value track;
    private final Value trackPoint;
    private final List<Value> routeClasses = new ArrayList<>();
    private final List<Value> mountainRefs = new ArrayList<>();
    private final List<Value> platformRefs = new ArrayList<>();
    private final List<Value> bikeRefs = new ArrayList<>();
    private final List<Value> vehicleRefs = new ArrayList<>();
    private final List<Value> backpackRefs = new ArrayList<>();
    private final List<Value> itemRefs = new ArrayList<>();
    private final List<CatalogRoute> routes = new ArrayList<>();
    /** Bike indices for an MTB route, then for a downhill route. */
    private final List<List<Integer>> bikesFor = new ArrayList<>();
    /** Vehicle indices by {@code (offRoad ? 2 : 0) + (withBike ? 1 : 0)}. */
    private final List<List<Integer>> vehiclesFor = new ArrayList<>();
    private final List<BigDecimal> itemVolumes = new ArrayList<>();

    private int counter;
    private int workouts;
    private int outings;
    private int tracked;
    private String latestMeal;
    private String latestNight;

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
            Khora workshop, Khora mountains, int trackPoints) {
        Graph g = graph;
        this.graph = graph;
        this.surface = surface;
        this.nutrition = nutrition;
        this.fitness = fitness;
        this.sleep = sleep;
        this.workshop = workshop;
        this.mountains = mountains;
        this.trackPoints = trackPoints;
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

        String ms = g.scopeNamed("Mountains").orElseThrow();
        outing = cls(g, "Outing", ms);
        track = cls(g, "Track", ms);
        trackPoint = cls(g, "TrackPoint", ms);
        for (String c : ROUTE_CLASSES) {
            routeClasses.add(cls(g, c, ms));
        }
        writeMountainsCatalog(g, ms);
    }

    /**
     * Creates, in one assert, the 5 mountains, 6 platforms, 10 bikes, 8 vehicles, 6 backpacks, 12 items and
     * 40 routes (10 of each kind, each imported from a platform other than Own), and the pick lists of the gear rules.
     */
    private void writeMountainsCatalog(Graph g, String ms) {
        Tuples t = new Tuples();
        for (int i = 0; i < MOUNTAINS.length; i++) {
            labelled(t, "_:mt" + i, cls(g, "Mountain", ms), MOUNTAINS[i]);
        }
        for (int i = 0; i < PLATFORMS.length; i++) {
            labelled(t, "_:pl" + i, cls(g, "Platform", ms), PLATFORMS[i]);
        }
        for (int i = 0; i < BIKES.length; i++) {
            BikeSpec b = BIKES[i];
            String n = "_:b" + i;
            labelled(t, n, cls(g, b.cls(), ms), b.label()).set(n, "travel_mm", num(b.travelMm()))
                    .set(n, "weight_kg", dec(b.weightKg())).set(n, "wheel_inch", dec(b.wheelInch()));
        }
        for (int i = 0; i < VEHICLES.length; i++) {
            VehicleSpec v = VEHICLES[i];
            String n = "_:v" + i;
            labelled(t, n, cls(g, v.cls(), ms), v.label()).set(n, "seats", num(v.seats()))
                    .set(n, "four_by_four", new Text(v.fourByFour()))
                    .set(n, "ground_clearance_mm", num(v.clearanceMm())).set(n, "bike_slots", num(v.bikeSlots()));
        }
        for (int i = 0; i < BACKPACKS.length; i++) {
            String n = "_:bp" + i;
            labelled(t, n, cls(g, "Backpack", ms), BACKPACKS[i].label())
                    .set(n, "capacity_l", dec(BACKPACKS[i].size())).set(n, "weight_kg", dec(BACKPACKS[i].weightKg()));
        }
        for (int i = 0; i < ITEMS.length; i++) {
            String n = "_:it" + i;
            labelled(t, n, cls(g, "Item", ms), ITEMS[i].label())
                    .set(n, "volume_l", dec(ITEMS[i].size())).set(n, "weight_kg", dec(ITEMS[i].weightKg()));
            itemVolumes.add(new BigDecimal(ITEMS[i].size()));
        }
        List<CatalogRoute> specs = new ArrayList<>();
        for (int i = 0; i < 4 * 10; i++) {
            int kind = i / 10;
            int j = i % 10;
            // mountain, source and access vary independently of each other (not all from i % 5)
            int mountain = (i + i / 5) % MOUNTAINS.length;
            int source = (i * 3 + i / 5) % OWN;
            String access = j % 5 == 4 ? "4x4 only" : j % 5 >= 2 ? "gravel" : "paved";
            int distance = switch (kind) {
                case 0 -> 5 + random.nextInt(20);
                case 1 -> 30 + random.nextInt(90);
                case 2 -> 15 + random.nextInt(50);
                default -> 2 + random.nextInt(8);
            };
            CatalogRoute r = new CatalogRoute(null, kind, mountain, access, distance, 200 + random.nextInt(1500),
                    DIFFICULTIES[random.nextInt(DIFFICULTIES.length)]);
            specs.add(r);
            String n = "_:r" + i;
            routeTuples(t, n, r, MOUNTAINS[mountain] + " " + ROUTE_WORDS[kind] + " " + (j + 1),
                    new Ref(new Temp("_:mt" + mountain)))
                    .set(n, "source", new Ref(new Temp("_:pl" + source)))
                    .set(n, "external_id", new Text(PLATFORMS[source].toLowerCase(java.util.Locale.ROOT) + "-" + (1000 + i)))
                    .set(n, "imported_at", new InstantValue(START.minus(Duration.ofDays(40 - i))));
            if (kind == 1) {
                t.set(n, "stages", num(2 + random.nextInt(5)));
            } else if (kind == 3) {
                t.set(n, "descent_m", num(300 + random.nextInt(1200)));
            }
        }
        List<Tuple> built = t.build();
        Map<String, Value> made = created(mountains.assertTuples(built, Optional.of(START)), built);
        collect(made, "_:mt", MOUNTAINS.length, mountainRefs);
        collect(made, "_:pl", PLATFORMS.length, platformRefs);
        collect(made, "_:b", BIKES.length, bikeRefs);
        collect(made, "_:v", VEHICLES.length, vehicleRefs);
        collect(made, "_:bp", BACKPACKS.length, backpackRefs);
        collect(made, "_:it", ITEMS.length, itemRefs);
        for (int i = 0; i < specs.size(); i++) {
            CatalogRoute r = specs.get(i);
            routes.add(new CatalogRoute(made.get("_:r" + i), r.kind(), r.mountain(), r.access(), r.distanceKm(),
                    r.ascentM(), r.difficulty()));
        }
        for (int downhill = 0; downhill < 2; downhill++) {
            List<Integer> fit = new ArrayList<>();
            for (int i = 0; i < BIKES.length; i++) {
                if (downhill == 0 || BIKES[i].travelMm() >= 160) {
                    fit.add(i);
                }
            }
            bikesFor.add(nonEmpty(fit, "bike"));
        }
        for (int key = 0; key < 4; key++) {
            boolean offRoad = key >= 2;
            boolean withBike = key % 2 == 1;
            List<Integer> fit = new ArrayList<>();
            for (int i = 0; i < VEHICLES.length; i++) {
                VehicleSpec v = VEHICLES[i];
                if ((!offRoad || (v.fourByFour().equals("yes") && v.clearanceMm() >= 200))
                        && (!withBike || v.bikeSlots() >= 1)) {
                    fit.add(i);
                }
            }
            vehiclesFor.add(nonEmpty(fit, "vehicle"));
        }
    }

    private static List<Integer> nonEmpty(List<Integer> fit, String what) {
        if (fit.isEmpty()) {
            throw new IllegalStateException("the catalog has no " + what + " for one of the gear rules");
        }
        return List.copyOf(fit);
    }

    private static Tuples labelled(Tuples t, String name, Value type, String label) {
        return t.create(name).set(name, "type", type).set(name, "label", new Text(label));
    }

    /** The tuples a catalog route and an own route share: class, label, mountain, length, ascent, difficulty, access. */
    private Tuples routeTuples(Tuples t, String n, CatalogRoute r, String label, Value mountain) {
        return labelled(t, n, routeClasses.get(r.kind()), label).set(n, "in_mountain", mountain)
                .set(n, "distance_km", num(r.distanceKm())).set(n, "ascent_m", num(r.ascentM()))
                .set(n, "difficulty", new Text(r.difficulty())).set(n, "access", new Text(r.access()));
    }

    private static void collect(Map<String, Value> made, String prefix, int n, List<Value> into) {
        for (int i = 0; i < n; i++) {
            into.add(made.get(prefix + i));
        }
    }

    /** Refs to the things the assert created, by temp name. */
    private static Map<String, Value> created(Receipt r, List<Tuple> tuples) {
        Map<String, Value> out = new HashMap<>();
        for (int i = 0; i < tuples.size(); i++) {
            Tuple t = tuples.get(i);
            if (t.attribute().isEmpty()) {
                out.put(((Temp) t.identity()).name(), new Ref(new Id(r.id() + "/" + i)));
            }
        }
        return out;
    }

    /**
     * The items packed from {@code start} on, wrapping, in catalog order: each that still fits in what is left of
     * {@code capacity} is taken, and packing stops at the first that does not fit. Empty when the first does not fit.
     */
    static List<Integer> pack(List<BigDecimal> volumes, BigDecimal capacity, int start) {
        List<Integer> out = new ArrayList<>();
        BigDecimal used = BigDecimal.ZERO;
        for (int k = 0; k < volumes.size(); k++) {
            int i = (start + k) % volumes.size();
            BigDecimal next = used.add(volumes.get(i));
            if (next.compareTo(capacity) > 0) {
                break;
            }
            used = next;
            out.add(i);
        }
        return out;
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
     * Loads the ontologies into the empty log, then opens the engine, the graph and the five
     * checked systems, and creates the 10 exercises, the 5 materials and the Mountains catalog; a tracked outing
     * gets {@link #DEFAULT_TRACK_POINTS} track points.
     */
    public static Generator open(Path repoRoot, Path log, Clock clock) {
        return open(repoRoot, log, clock, DEFAULT_TRACK_POINTS);
    }

    /** As {@link #open(Path, Path, Clock)}, with {@code trackPoints} TrackPoints per tracked outing. */
    public static Generator open(Path repoRoot, Path log, Clock clock, int trackPoints) {
        if (trackPoints < 0) {
            throw new IllegalArgumentException("trackPoints must not be negative: " + trackPoints);
        }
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
        Khora m = system(engine, clock, graph, surface, "mountains", "Mountains");
        Generator gen = new Generator(graph, surface, n, f, s, w, m, trackPoints);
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
     * used up (checked before each record, or before each group when {@code batch > 1}). The counters and the
     * latest meal and night carry over between calls.
     *
     * <p>With {@code batch > 1} the records go in groups of up to {@code batch} through {@code assertAll}: a
     * group is split by domain, each domain's records in order, and the five domains are called in the order
     * Sleep, Nutrition, Fitness, Mountains, Workshop. A thing made in one draft cannot be referred to by another draft
     * of the group, so {@code after_meal} and {@code after_night} point to the latest meal or night of an earlier
     * group, and a workout or outing of the first group gets none. Within a group the log order therefore differs from the record order.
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
            case 'M' -> { t = outing(at); k = mountains; }
            default -> { t = projectRecord(at); k = workshop; }
        }
        Receipt r = k.assertTuples(t.build(), Optional.of(at));
        if (kind == 'N') {
            latestMeal = r.id() + "/0";
        } else if (kind == 'S') {
            latestNight = r.id() + "/0";
        }
        counter++;
    }

    private void writeGroup(int n) {
        List<Draft> sleepDrafts = new ArrayList<>();
        List<Draft> nutritionDrafts = new ArrayList<>();
        List<Draft> fitnessDrafts = new ArrayList<>();
        List<Draft> mountainsDrafts = new ArrayList<>();
        List<Draft> workshopDrafts = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Instant at = START.plusSeconds(60L * counter);
            char kind = ORDER.charAt(counter % ORDER.length());
            switch (kind) {
                case 'S' -> sleepDrafts.add(new Draft(night(at).build(), Optional.of(at)));
                case 'N' -> nutritionDrafts.add(new Draft(meal(at).build(), Optional.of(at)));
                case 'F' -> fitnessDrafts.add(new Draft(workout(at).build(), Optional.of(at)));
                case 'M' -> mountainsDrafts.add(new Draft(outing(at).build(), Optional.of(at)));
                default -> workshopDrafts.add(new Draft(projectRecord(at).build(), Optional.of(at)));
            }
            counter++;
        }
        // the workouts and outings above read latestMeal and latestNight, which are only updated here: a meal or
        // night of this group is out of reach
        List<Receipt> nights = sleep.assertAll(sleepDrafts);
        List<Receipt> meals = nutrition.assertAll(nutritionDrafts);
        fitness.assertAll(fitnessDrafts);
        mountains.assertAll(mountainsDrafts);
        workshop.assertAll(workshopDrafts);
        if (!meals.isEmpty()) {
            latestMeal = meals.get(meals.size() - 1).id() + "/0";
        }
        if (!nights.isEmpty()) {
            latestNight = nights.get(nights.size() - 1).id() + "/0";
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

    /** One outing, its gear, and every second time its track, track points and maybe an own route. */
    private Tuples outing(Instant at) {
        outings++;
        CatalogRoute route = routes.get(random.nextInt(routes.size()));
        int minutes = 60 + random.nextInt(480);
        Tuples t = new Tuples().create("_:o").set("_:o", "type", outing)
                .set("_:o", "started_at", new InstantValue(at))
                .set("_:o", "on_route", route.ref())
                .set("_:o", "duration_min", num(minutes));
        boolean biking = route.kind() >= 2;
        if (biking) {
            List<Integer> fit = bikesFor.get(route.kind() == 3 ? 1 : 0);
            t.set("_:o", "with_bike", bikeRefs.get(fit.get(random.nextInt(fit.size()))));
        } else {
            int backpack = random.nextInt(BACKPACKS.length);
            t.set("_:o", "with_backpack", backpackRefs.get(backpack));
            for (int item : pack(itemVolumes, new BigDecimal(BACKPACKS[backpack].size()), random.nextInt(ITEMS.length))) {
                t.set("_:o", "packed", itemRefs.get(item));
            }
        }
        List<Integer> vehicles = vehiclesFor.get((route.access().equals("4x4 only") ? 2 : 0) + (biking ? 1 : 0));
        t.set("_:o", "by_vehicle", vehicleRefs.get(vehicles.get(random.nextInt(vehicles.size()))));
        if (outings % 2 == 0 && latestNight != null) {
            t.set("_:o", "after_night", new Ref(new Id(latestNight)));
        }
        if (outings % 2 == 0) {
            tracked++;
            t.create("_:t").set("_:t", "type", track).set("_:o", "tracked_by", new Ref(new Temp("_:t")));
            String[] start = MOUNTAIN_AT[route.mountain()];
            BigDecimal lat = new BigDecimal(start[0]);
            BigDecimal lon = new BigDecimal(start[1]);
            int ele = 900 + random.nextInt(1200);
            for (int i = 0; i < trackPoints; i++) {
                String p = "_:tp" + i;
                lat = lat.add(BigDecimal.valueOf(random.nextInt(200) - 50, 5));
                lon = lon.add(BigDecimal.valueOf(random.nextInt(200) - 50, 5));
                ele += random.nextInt(41) - 15;
                t.create(p).set(p, "type", trackPoint).set(p, "in_track", new Ref(new Temp("_:t")))
                        .set(p, "lat", new Number(lat)).set(p, "lon", new Number(lon)).set(p, "ele_m", num(ele))
                        .set(p, "at", new InstantValue(at.plusSeconds(60L * minutes * i / Math.max(1, trackPoints))));
            }
            if (tracked % 10 == 0) {
                routeTuples(t, "_:r", route, "Own " + ROUTE_WORDS[route.kind()] + " " + tracked,
                        mountainRefs.get(route.mountain()))
                        .set("_:r", "source", platformRefs.get(OWN))
                        .set("_:r", "from_track", new Ref(new Temp("_:t")));
            }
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

    private static Value dec(String n) {
        return new Number(new BigDecimal(n));
    }
}
