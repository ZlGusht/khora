package khora.graph;

import static khora.graph.GraphTest.assertOf;
import static khora.graph.GraphTest.create;
import static khora.graph.GraphTest.ref;
import static khora.graph.GraphTest.retract;
import static khora.graph.GraphTest.statement;
import static khora.graph.GraphTest.tuple;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import khora.event.Event;
import khora.event.Query.ByType;
import khora.event.Result.Thing;
import khora.event.Tuple;
import khora.event.Value.Ref;
import khora.ontology.Core;
import org.junit.jupiter.api.Test;

/** The index answers every class query exactly as the old scan over all live type statements did. */
class ClassIndexEquivalenceTest {

    /** A type statement the test asserted: its id, its thing, the class its value names, the thing's scope if any. */
    private record Typed(String statementId, String thing, String type, String scope) {}

    @Test
    void indexEqualsTheOldScanOnRandomGraphs() {
        Random random = new Random(7);
        for (int round = 0; round < 200; round++) {
            Graph g = new Graph();
            g.apply(Core.seed(GraphTest.ME));
            List<String> classes = new ArrayList<>();
            List<String> scopes = new ArrayList<>();
            List<Tuple> setup = new ArrayList<>();
            int nClasses = 1 + random.nextInt(8);
            for (int c = 0; c < nClasses; c++) {
                setup.add(create("_:c" + c));
                setup.add(tuple("_:c" + c, "type", ref(Core.CLASS)));
            }
            setup.add(create("_:s0"));
            setup.add(create("_:s1"));
            Event setupEvent = assertOf(setup);
            g.apply(setupEvent);
            for (int c = 0; c < nClasses; c++) {
                classes.add(setupEvent.id() + "/" + (2 * c));
            }
            scopes.add(setupEvent.id() + "/" + (2 * nClasses));
            scopes.add(setupEvent.id() + "/" + (2 * nClasses + 1));

            List<String> retractable = new ArrayList<>();
            List<Typed> typed = new ArrayList<>();
            int edges = random.nextInt(2 * nClasses + 1);
            List<Tuple> subs = new ArrayList<>();
            for (int e = 0; e < edges; e++) {
                subs.add(statement(pick(random, classes), "subClassOf", ref(pick(random, classes))));
            }
            Event subEvent = assertOf(subs);
            g.apply(subEvent);
            for (int e = 0; e < edges; e++) {
                retractable.add(subEvent.id() + "/" + e);
            }

            int nThings = random.nextInt(31);
            for (int t = 0; t < nThings; t++) {
                List<Tuple> tuples = new ArrayList<>();
                tuples.add(create("_:t"));
                int types = 1 + random.nextInt(2);
                for (int k = 0; k < types; k++) {
                    tuples.add(tuple("_:t", "type", ref(pick(random, classes))));
                }
                String scope = null;
                if (random.nextBoolean()) {
                    scope = pick(random, scopes);
                    tuples.add(tuple("_:t", "member_of", ref(scope)));
                }
                Event te = assertOf(tuples);
                g.apply(te);
                for (int k = 1; k <= types; k++) {
                    retractable.add(te.id() + "/" + k);
                    typed.add(new Typed(te.id() + "/" + k, te.id() + "/0", ((khora.event.Identity.Id) ((Ref) tuples.get(k).value().get()).target()).value(), scope));
                }
            }
            List<Tuple> retractions = new ArrayList<>();
            for (String id : retractable) {
                if (random.nextInt(5) == 0) {
                    retractions.add(retract(id));
                }
            }
            if (!retractions.isEmpty()) {
                g.apply(assertOf(retractions));
            }

            List<Optional<String>> scopeChoices = List.of(Optional.empty(), Optional.of(scopes.get(0)), Optional.of(scopes.get(1)));
            for (String cls : classes) {
                for (Optional<String> scope : scopeChoices) {
                    ByType q = new ByType(cls, scope, Optional.empty(), Optional.empty(), Optional.empty());
                    List<String> got = g.query(q).things().stream().map(Thing::id).toList();
                    assertEquals(oldScan(g, q, typed), got, "round " + round + " class " + cls);
                }
            }
        }
    }

    private static String pick(Random random, List<String> from) {
        return from.get(random.nextInt(from.size()));
    }

    /**
     * The old algorithm, written from its description: walk every live type statement in apply
     * order, keep those whose type has the class among its superclasses, filter by scope, and
     * de-duplicate in first-seen order. A statement is live when the view still knows its subject.
     */
    private static List<String> oldScan(Graph g, ByType q, List<Typed> typed) {
        Set<String> out = new LinkedHashSet<>();
        for (Typed t : typed) {
            boolean live = g.statementSubject(t.statementId()).isPresent();
            if (live
                    && g.superClassesOf(t.type()).contains(q.classId())
                    && (q.scopeId().isEmpty() || q.scopeId().get().equals(t.scope()))) {
                out.add(t.thing());
            }
        }
        return List.copyOf(out);
    }
}
