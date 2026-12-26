package khora.examples.load;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import khora.engine.LoggedEvent;
import khora.event.Action;
import khora.event.Identity;
import khora.event.Query;
import khora.event.Tuple;
import khora.event.Value;
import khora.graph.Graph;
import khora.log.file.FileEventLog;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GeneratorTest {

    private static final Path ROOT = Path.of("").toAbsolutePath().getParent().getParent();
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-26T09:00:00Z"), ZoneOffset.UTC);

    @TempDir
    Path dir;

    private static int count(Graph g, String label, String scopeLabel) {
        String scope = g.scopeNamed(scopeLabel).orElseThrow();
        String cls = Domains.classIn(g, label, scope);
        return g.query(new Query.ByType(cls, Optional.of(scope), Optional.empty(), Optional.empty(), Optional.empty()))
                .things().size();
    }

    /** The record asserts of a log: those by a system, after the three up-front catalog creates. */
    private static List<LoggedEvent> records(Path log) {
        return new FileEventLog(log).readFrom(1).stream()
                .filter(e -> e.event().body().by().id().startsWith("system:"))
                .skip(3)
                .toList();
    }

    private static List<Tuple> tuples(LoggedEvent e) {
        return ((Action.Assert) e.event().body().action()).tuples();
    }

    private static long with(LoggedEvent e, String attribute) {
        return tuples(e).stream().filter(t -> t.attribute().equals(Optional.of(attribute))).count();
    }

    private static char kind(LoggedEvent e) {
        if (with(e, "on_route") == 1) {
            return 'M';
        }
        if (with(e, "went_to_bed_at") == 1) {
            return 'S';
        }
        if (with(e, "eaten_at") == 1) {
            return 'N';
        }
        if (with(e, "started_at") == 1) {
            return 'F';
        }
        assertEquals(1, with(e, "ordered_at"));
        return 'W';
    }

    private static List<String> lines(Path log) throws Exception {
        return Files.readAllLines(log).stream()
                .map(l -> l.replaceAll("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}", "ID"))
                .toList();
    }

    @Test
    void writesTheMixInOrder() {
        Path log = dir.resolve("a.jsonl");
        Generator gen = Generator.open(ROOT, log, CLOCK);
        Generator.Written w = gen.write(20, Duration.ofMinutes(1));
        assertEquals(20, w.records());
        assertEquals(20, w.events());
        assertFalse(w.stoppedAtLimit());
        Graph g = gen.graph();
        assertEquals(9, count(g, "Night", "Sleep"));
        assertEquals(4, count(g, "Meal", "Nutrition"));
        assertEquals(3, count(g, "Workout", "Fitness"));
        assertEquals(1, count(g, "Project", "Workshop"));
        assertEquals(3, count(g, "Outing", "Mountains"));
        assertEquals(10, count(g, "Exercise", "Fitness"));
        assertEquals(5, count(g, "Material", "Workshop"));

        List<LoggedEvent> records = records(log);
        assertEquals(20, records.size());
        StringBuilder kinds = new StringBuilder();
        for (int i = 0; i < records.size(); i++) {
            LoggedEvent e = records.get(i);
            char k = kind(e);
            kinds.append(k);
            assertEquals(Optional.of(Instant.parse("2026-01-01T00:00:00Z").plusSeconds(60L * i)),
                    e.event().occurred());
            switch (k) {
                case 'S' -> assertEquals(4, with(e, "phase_kind"));
                case 'N' -> {
                    assertEquals(1, with(e, "contains"));
                    assertEquals(1, with(e, "label"));
                }
                case 'F' -> {
                    assertEquals(3, with(e, "reps"));
                    assertEquals(3, with(e, "of_exercise"));
                }
                case 'M' -> assertEquals(1, with(e, "by_vehicle"));
                default -> assertEquals(6, with(e, "of_material"));
            }
        }
        assertEquals("SNSFMSNSFSWMSNSFMSNS", kinds.toString());
    }

    @Test
    void statementsAreCountedFromTheLoggedTuples() {
        Path log = dir.resolve("a.jsonl");
        Generator gen = Generator.open(ROOT, log, CLOCK);
        Generator.Written w = gen.write(10, Duration.ofMinutes(1));
        long logged = records(log).stream()
                .mapToLong(e -> tuples(e).stream().filter(t -> t.attribute().isPresent()).count()).sum();
        assertEquals(logged, w.statements());
        assertTrue(logged > 0);
        Generator.Written more = gen.write(10, Duration.ofMinutes(1));
        long all = records(log).stream()
                .mapToLong(e -> tuples(e).stream().filter(t -> t.attribute().isPresent()).count()).sum();
        assertEquals(all, w.statements() + more.statements());
    }

    @Test
    void splitWritesEqualOneWrite() throws Exception {
        Path a = dir.resolve("a.jsonl");
        Path b = dir.resolve("b.jsonl");
        Generator split = Generator.open(ROOT, a, CLOCK);
        split.write(5, Duration.ofMinutes(1));
        split.write(5, Duration.ofMinutes(1));
        Generator.open(ROOT, b, CLOCK).write(10, Duration.ofMinutes(1));
        assertEquals(lines(b), lines(a));
    }

    @Test
    void aZeroLimitWritesNothing() {
        Generator.Written w = Generator.open(ROOT, dir.resolve("a.jsonl"), CLOCK).write(10, Duration.ZERO);
        assertEquals(0, w.records());
        assertEquals(0, w.statements());
        assertTrue(w.stoppedAtLimit());
    }

    @Test
    void isDeterministic() throws Exception {
        Path a = dir.resolve("a.jsonl");
        Path b = dir.resolve("b.jsonl");
        Generator.open(ROOT, a, CLOCK).write(50, Duration.ofMinutes(1));
        Generator.open(ROOT, b, CLOCK).write(50, Duration.ofMinutes(1));
        assertEquals(lines(a), lines(b));
    }

    @Test
    void everySecondWorkoutFollowsTheLatestMeal() {
        Path log = dir.resolve("a.jsonl");
        Generator.open(ROOT, log, CLOCK).write(40, Duration.ofMinutes(1));
        String latestMeal = null;
        int workouts = 0;
        int after = 0;
        for (LoggedEvent e : records(log)) {
            char k = kind(e);
            if (k == 'N') {
                latestMeal = e.event().id() + "/0";
            } else if (k == 'F') {
                workouts++;
                List<Tuple> refs = tuples(e).stream()
                        .filter(t -> t.attribute().equals(Optional.of("after_meal"))).toList();
                if (workouts % 2 == 0) {
                    assertEquals(1, refs.size());
                    assertEquals(new Value.Ref(new Identity.Id(latestMeal)), refs.get(0).value().orElseThrow());
                    after++;
                } else {
                    assertEquals(0, refs.size());
                }
            }
        }
        assertEquals(7, workouts);
        assertEquals(3, after);
    }

    /** The records of a log in record order (by occurred instant), whatever order a group put them in. */
    private static List<LoggedEvent> inRecordOrder(Path log) {
        return records(log).stream().sorted(java.util.Comparator.comparing(e -> e.event().occurred().orElseThrow()))
                .toList();
    }

    private static int index(LoggedEvent e) {
        return (int) (java.time.Duration.between(Instant.parse("2026-01-01T00:00:00Z"), e.event().occurred().orElseThrow())
                .toSeconds() / 60);
    }

    @Test
    void batchedWriteMatchesTheMix() {
        Path one = dir.resolve("one.jsonl");
        Path grouped = dir.resolve("grouped.jsonl");
        Generator.open(ROOT, one, CLOCK).write(2000, Duration.ofMinutes(1), 1);
        Generator.Written w = Generator.open(ROOT, grouped, CLOCK).write(2000, Duration.ofMinutes(1), 500);
        assertEquals(2000, w.records());
        assertEquals(2000, w.events());
        assertFalse(w.stoppedAtLimit());
        assertTrue(w.statements() > 0);
        StringBuilder a = new StringBuilder();
        records(one).forEach(e -> a.append(kind(e)));
        StringBuilder b = new StringBuilder();
        List<LoggedEvent> ordered = inRecordOrder(grouped);
        assertEquals(2000, ordered.size());
        for (int i = 0; i < ordered.size(); i++) {
            assertEquals(i, index(ordered.get(i)));
            b.append(kind(ordered.get(i)));
        }
        assertEquals(a.toString(), b.toString());
    }

    @Test
    void batchedAfterMealPointsToAnEarlierGroup() {
        Path log = dir.resolve("a.jsonl");
        Generator.open(ROOT, log, CLOCK).write(2000, Duration.ofMinutes(1), 500);
        List<LoggedEvent> ordered = inRecordOrder(log);
        java.util.Map<String, Integer> mealIndex = new java.util.HashMap<>();
        for (LoggedEvent e : ordered) {
            if (kind(e) == 'N') {
                mealIndex.put(e.event().id() + "/0", index(e));
            }
        }
        int workouts = 0;
        int after = 0;
        for (LoggedEvent e : ordered) {
            if (kind(e) != 'F') {
                continue;
            }
            workouts++;
            int group = index(e) / 500;
            List<Tuple> refs = tuples(e).stream().filter(t -> t.attribute().equals(Optional.of("after_meal")))
                    .toList();
            if (workouts % 2 != 0 || group == 0) {
                assertEquals(0, refs.size(), "workout " + workouts);
                continue;
            }
            assertEquals(1, refs.size(), "workout " + workouts);
            Value.Ref ref = (Value.Ref) refs.get(0).value().orElseThrow();
            int meal = mealIndex.get(((Identity.Id) ref.target()).value());
            assertTrue(meal < group * 500, "meal " + meal + " of workout in group " + group);
            assertTrue(meal >= (group - 1) * 500);
            int latest = mealIndex.values().stream().filter(i -> i < group * 500).max(Integer::compare).orElseThrow();
            assertEquals(latest, meal);
            after++;
        }
        assertTrue(after > 100, "after " + after);
    }

    @Test
    void batchedIsDeterministic() throws Exception {
        Path a = dir.resolve("a.jsonl");
        Path b = dir.resolve("b.jsonl");
        Generator.open(ROOT, a, CLOCK).write(700, Duration.ofMinutes(1), 300);
        Generator.open(ROOT, b, CLOCK).write(700, Duration.ofMinutes(1), 300);
        assertEquals(lines(a), lines(b));
    }

    @Test
    void batchOneIsTheTwoArgumentWrite() throws Exception {
        Path a = dir.resolve("a.jsonl");
        Path b = dir.resolve("b.jsonl");
        Generator.open(ROOT, a, CLOCK).write(50, Duration.ofMinutes(1));
        Generator.open(ROOT, b, CLOCK).write(50, Duration.ofMinutes(1), 1);
        assertEquals(lines(a), lines(b));
    }

    @Test
    void aBatchedWriteStopsAtTheLimitBeforeAGroup() {
        Generator.Written w = Generator.open(ROOT, dir.resolve("a.jsonl"), CLOCK).write(10, Duration.ZERO, 5);
        assertEquals(0, w.records());
        assertTrue(w.stoppedAtLimit());
    }

    @Test
    void stopsAtTheLimit() {
        Generator gen = Generator.open(ROOT, dir.resolve("a.jsonl"), CLOCK);
        Generator.Written w = gen.write(1_000_000, Duration.ofMillis(200));
        assertTrue(w.stoppedAtLimit());
        assertTrue(w.records() < 1_000_000);
        assertTrue(w.records() > 0);
    }

    // ---- Mountains ----

    /** Every asserted statement of a log, by thing id then attribute, with temp names resolved to stored ids. */
    private static java.util.Map<String, java.util.Map<String, List<Value>>> facts(Path log) {
        java.util.Map<String, java.util.Map<String, List<Value>>> out = new java.util.HashMap<>();
        for (LoggedEvent e : new FileEventLog(log).readFrom(1)) {
            if (!(e.event().body().action() instanceof Action.Assert a)) {
                continue;
            }
            java.util.Map<String, String> temps = new java.util.HashMap<>();
            List<Tuple> ts = a.tuples();
            for (int i = 0; i < ts.size(); i++) {
                if (ts.get(i).attribute().isEmpty() && ts.get(i).identity() instanceof Identity.Temp t) {
                    temps.put(t.name(), e.event().id() + "/" + i);
                }
            }
            for (Tuple t : ts) {
                if (t.attribute().isEmpty()) {
                    continue;
                }
                Value v = t.value().orElseThrow();
                if (v instanceof Value.Ref r && r.target() instanceof Identity.Temp tt) {
                    v = new Value.Ref(new Identity.Id(temps.get(tt.name())));
                }
                out.computeIfAbsent(id(t.identity(), temps), k -> new java.util.HashMap<>())
                        .computeIfAbsent(t.attribute().get(), k -> new java.util.ArrayList<>()).add(v);
            }
        }
        return out;
    }

    private static String id(Identity i, java.util.Map<String, String> temps) {
        return i instanceof Identity.Temp t ? temps.get(t.name()) : ((Identity.Id) i).value();
    }

    private static List<Value> all(java.util.Map<String, List<Value>> thing, String attribute) {
        return thing.getOrDefault(attribute, List.of());
    }

    private static Optional<Value> one(java.util.Map<String, List<Value>> thing, String attribute) {
        List<Value> vs = all(thing, attribute);
        assertTrue(vs.size() <= 1, attribute + " " + vs);
        return vs.stream().findFirst();
    }

    private static String ref(java.util.Map<String, List<Value>> thing, String attribute) {
        return ((Identity.Id) ((Value.Ref) one(thing, attribute).orElseThrow()).target()).value();
    }

    private static java.math.BigDecimal number(java.util.Map<String, List<Value>> thing, String attribute) {
        return ((Value.Number) one(thing, attribute).orElseThrow()).v();
    }

    private static String text(java.util.Map<String, List<Value>> thing, String attribute) {
        return ((Value.Text) one(thing, attribute).orElseThrow()).v();
    }

    private static String mountainsClass(Graph g, String label) {
        return Domains.classIn(g, label, g.scopeNamed("Mountains").orElseThrow());
    }

    /** The outing of each Mountains record, in record order. */
    private static List<String> outings(Path log) {
        return inRecordOrder(log).stream().filter(e -> kind(e) == 'M').map(e -> e.event().id() + "/0").toList();
    }

    @Test
    void kindSequenceIncludesMountains() {
        for (int batch : new int[] {1, 7}) {
            Path log = dir.resolve("k" + batch + ".jsonl");
            Generator.open(ROOT, log, CLOCK).write(24, Duration.ofMinutes(1), batch);
            StringBuilder kinds = new StringBuilder();
            inRecordOrder(log).forEach(e -> kinds.append(kind(e)));
            assertEquals("SNSFMSNSFSWM".repeat(2), kinds.toString(), "batch " + batch);
        }
    }

    @Test
    void outingsKeepTheGearRules() {
        for (int batch : new int[] {1, 100}) {
            Path log = dir.resolve("g" + batch + ".jsonl");
            Generator gen = Generator.open(ROOT, log, CLOCK, 2);
            gen.write(600, Duration.ofMinutes(1), batch);
            Graph g = gen.graph();
            String downhill = mountainsClass(g, "DownhillRoute");
            String mtb = mountainsClass(g, "MtbRoute");
            var facts = facts(log);
            List<String> outings = outings(log);
            assertEquals(100, outings.size());
            int downhills = 0;
            int offRoad = 0;
            int packedSets = 0;
            int withBike = 0;
            for (String o : outings) {
                var outing = facts.get(o);
                var route = facts.get(ref(outing, "on_route"));
                String cls = ref(route, "type");
                var vehicle = facts.get(ref(outing, "by_vehicle"));
                boolean biking = cls.equals(downhill) || cls.equals(mtb);
                assertEquals(biking, one(outing, "with_bike").isPresent(), o);
                assertEquals(!biking, one(outing, "with_backpack").isPresent(), o);
                if (one(outing, "with_backpack").isPresent()) {
                    java.math.BigDecimal capacity = number(facts.get(ref(outing, "with_backpack")), "capacity_l");
                    java.math.BigDecimal volume = all(outing, "packed").stream()
                            .map(v -> number(facts.get(((Identity.Id) ((Value.Ref) v).target()).value()), "volume_l"))
                            .reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add);
                    assertTrue(volume.compareTo(capacity) <= 0, volume + " > " + capacity);
                    if (!all(outing, "packed").isEmpty()) {
                        packedSets++;
                    }
                } else {
                    assertTrue(all(outing, "packed").isEmpty(), o);
                }
                if (cls.equals(downhill)) {
                    downhills++;
                    assertTrue(number(facts.get(ref(outing, "with_bike")), "travel_mm").intValue() >= 160, o);
                }
                if (text(route, "access").equals("4x4 only")) {
                    offRoad++;
                    assertEquals("yes", text(vehicle, "four_by_four"), o);
                    assertTrue(number(vehicle, "ground_clearance_mm").intValue() >= 200, o);
                }
                if (one(outing, "with_bike").isPresent()) {
                    withBike++;
                    assertTrue(number(vehicle, "bike_slots").intValue() >= 1, o);
                }
            }
            assertTrue(downhills > 0 && offRoad > 0 && packedSets > 0 && withBike > 0,
                    downhills + " " + offRoad + " " + packedSets + " " + withBike);
        }
    }

    @Test
    void packingStopsAtTheFirstItemThatDoesNotFit() {
        List<java.math.BigDecimal> v = java.util.stream.Stream.of("4", "3", "5", "1")
                .map(java.math.BigDecimal::new).toList();
        assertEquals(List.of(2, 3, 0), Generator.pack(v, new java.math.BigDecimal("10"), 2));
        assertEquals(List.of(1), Generator.pack(v, new java.math.BigDecimal("4"), 1));
        assertEquals(List.of(), Generator.pack(v, new java.math.BigDecimal("4"), 2));
        assertEquals(List.of(0, 1, 2, 3), Generator.pack(v, new java.math.BigDecimal("100"), 0));
    }

    /** Track id to its number of TrackPoints. */
    private static java.util.Map<String, Integer> pointsPerTrack(java.util.Map<String, java.util.Map<String, List<Value>>> facts) {
        java.util.Map<String, Integer> out = new java.util.HashMap<>();
        for (var thing : facts.values()) {
            if (thing.containsKey("in_track")) {
                out.merge(ref(thing, "in_track"), 1, Integer::sum);
            }
        }
        return out;
    }

    @Test
    void everySecondOutingIsTracked() {
        Path log = dir.resolve("t.jsonl");
        Generator gen = Generator.open(ROOT, log, CLOCK, 5);
        gen.write(120, Duration.ofMinutes(1));
        String track = mountainsClass(gen.graph(), "Track");
        String point = mountainsClass(gen.graph(), "TrackPoint");
        var facts = facts(log);
        var points = pointsPerTrack(facts);
        List<String> outings = outings(log);
        assertEquals(20, outings.size());
        for (int i = 0; i < outings.size(); i++) {
            var outing = facts.get(outings.get(i));
            if ((i + 1) % 2 == 0) {
                String t = ref(outing, "tracked_by");
                assertEquals(track, ref(facts.get(t), "type"));
                assertEquals(5, points.get(t), "outing " + (i + 1));
                assertTrue(outings.get(i).startsWith(t.substring(0, t.lastIndexOf('/'))), "same draft");
            } else {
                assertTrue(one(outing, "tracked_by").isEmpty(), "outing " + (i + 1));
            }
        }
        assertEquals(10, points.size());
        long typedPoints = facts.values().stream().filter(t -> t.containsKey("in_track"))
                .filter(t -> ref(t, "type").equals(point)).count();
        assertEquals(50, typedPoints);

        Path byDefault = dir.resolve("d.jsonl");
        Generator.open(ROOT, byDefault, CLOCK).write(24, Duration.ofMinutes(1));
        var defaults = pointsPerTrack(facts(byDefault));
        assertEquals(2, defaults.size());
        assertTrue(defaults.values().stream().allMatch(n -> n == Generator.DEFAULT_TRACK_POINTS), defaults.toString());
        assertEquals(20, Generator.DEFAULT_TRACK_POINTS);
    }

    @Test
    void everyTenthTrackedOutingMakesAnOwnRoute() {
        Path log = dir.resolve("r.jsonl");
        Generator gen = Generator.open(ROOT, log, CLOCK, 2);
        Generator.Written w = gen.write(600, Duration.ofMinutes(1), 1000);
        assertEquals(600, w.records());
        var facts = facts(log);
        Value platform = new Value.Ref(new Identity.Id(mountainsClass(gen.graph(), "Platform")));
        String own = facts.entrySet().stream()
                .filter(e -> all(e.getValue(), "type").contains(platform))
                .filter(e -> text(e.getValue(), "label").equals("Own")).map(java.util.Map.Entry::getKey)
                .findFirst().orElseThrow();
        java.util.Map<String, String> outingOfTrack = new java.util.HashMap<>();
        List<String> outings = outings(log);
        int tracked = 0;
        List<String> expectedTracks = new java.util.ArrayList<>();
        for (String o : outings) {
            Optional<Value> t = one(facts.get(o), "tracked_by");
            if (t.isPresent()) {
                tracked++;
                String track = ref(facts.get(o), "tracked_by");
                outingOfTrack.put(track, o);
                if (tracked % 10 == 0) {
                    expectedTracks.add(track);
                }
            }
        }
        assertEquals(50, tracked);
        int catalog = 0;
        List<String> ownTracks = new java.util.ArrayList<>();
        for (var e : facts.entrySet()) {
            var route = e.getValue();
            if (!route.containsKey("in_mountain")) {
                continue;
            }
            if (route.containsKey("from_track")) {
                String track = ref(route, "from_track");
                ownTracks.add(track);
                assertEquals(own, ref(route, "source"));
                assertTrue(one(route, "external_id").isEmpty() && one(route, "imported_at").isEmpty());
                var outingRoute = facts.get(ref(facts.get(outingOfTrack.get(track)), "on_route"));
                assertEquals(ref(outingRoute, "type"), ref(route, "type"));
                assertEquals(ref(outingRoute, "in_mountain"), ref(route, "in_mountain"));
                assertTrue(e.getKey().startsWith(track.substring(0, track.lastIndexOf('/') + 1)), "same draft");
            } else {
                catalog++;
                assertTrue(!ref(route, "source").equals(own));
                assertTrue(one(route, "external_id").isPresent() && one(route, "imported_at").isPresent());
            }
        }
        assertEquals(40, catalog);
        assertEquals(new java.util.HashSet<>(expectedTracks), new java.util.HashSet<>(ownTracks));
        assertEquals(5, ownTracks.size());
    }

    @Test
    void afterNightPointsToAnEarlierNight() {
        Path one = dir.resolve("n1.jsonl");
        Generator.open(ROOT, one, CLOCK, 2).write(120, Duration.ofMinutes(1));
        String latestNight = null;
        int outings = 0;
        for (LoggedEvent e : records(one)) {
            char k = kind(e);
            if (k == 'S') {
                latestNight = e.event().id() + "/0";
            } else if (k == 'M') {
                outings++;
                List<Tuple> refs = tuples(e).stream()
                        .filter(t -> t.attribute().equals(Optional.of("after_night"))).toList();
                if (outings % 2 == 0) {
                    assertEquals(1, refs.size());
                    assertEquals(new Value.Ref(new Identity.Id(latestNight)), refs.get(0).value().orElseThrow());
                } else {
                    assertEquals(0, refs.size());
                }
            }
        }
        assertEquals(20, outings);

        Path grouped = dir.resolve("n100.jsonl");
        Generator.open(ROOT, grouped, CLOCK, 2).write(600, Duration.ofMinutes(1), 100);
        List<LoggedEvent> ordered = inRecordOrder(grouped);
        java.util.Map<String, Integer> nightIndex = new java.util.HashMap<>();
        for (LoggedEvent e : ordered) {
            if (kind(e) == 'S') {
                nightIndex.put(e.event().id() + "/0", index(e));
            }
        }
        outings = 0;
        int after = 0;
        for (LoggedEvent e : ordered) {
            if (kind(e) != 'M') {
                continue;
            }
            outings++;
            int group = index(e) / 100;
            List<Tuple> refs = tuples(e).stream().filter(t -> t.attribute().equals(Optional.of("after_night")))
                    .toList();
            if (outings % 2 != 0 || group == 0) {
                assertEquals(0, refs.size(), "outing " + outings);
                continue;
            }
            assertEquals(1, refs.size(), "outing " + outings);
            int night = nightIndex.get(((Identity.Id) ((Value.Ref) refs.get(0).value().orElseThrow()).target()).value());
            int latest = nightIndex.values().stream().filter(i -> i < group * 100).max(Integer::compare).orElseThrow();
            assertEquals(latest, night);
            after++;
        }
        assertEquals(42, after);
    }

    @Test
    void mountainsIsDeterministic() throws Exception {
        for (int batch : new int[] {1, 50}) {
            Path a = dir.resolve("a" + batch + ".jsonl");
            Path b = dir.resolve("b" + batch + ".jsonl");
            Generator.open(ROOT, a, CLOCK, 3).write(240, Duration.ofMinutes(1), batch);
            Generator.open(ROOT, b, CLOCK, 3).write(240, Duration.ofMinutes(1), batch);
            assertEquals(lines(a), lines(b), "batch " + batch);
        }
    }

    @Test
    void catalogRoutesVaryMountainSourceAndAccessIndependently() {
        Path log = dir.resolve("v.jsonl");
        Generator.open(ROOT, log, CLOCK).write(12, Duration.ofMinutes(1), 1000);
        var combos = new java.util.HashSet<List<String>>();
        var sourcesOf4x4 = new java.util.HashSet<String>();
        var mountainsOfPaved = new java.util.HashSet<String>();
        for (var route : facts(log).values()) {
            if (route.containsKey("in_mountain") && !route.containsKey("from_track")) {
                combos.add(List.of(ref(route, "in_mountain"), ref(route, "source"), text(route, "access")));
                if (text(route, "access").equals("4x4 only")) {
                    sourcesOf4x4.add(ref(route, "source"));
                }
                if (text(route, "access").equals("paved")) {
                    mountainsOfPaved.add(ref(route, "in_mountain"));
                }
            }
        }
        assertTrue(combos.size() > 20, "combinations " + combos.size());
        assertTrue(sourcesOf4x4.size() > 1, "4x4 routes come from several sources");
        assertTrue(mountainsOfPaved.size() > 1, "paved routes lie in several mountains");
    }
}
