package khora.ontology;

import java.util.List;
import khora.engine.Delivery;
import khora.engine.Engine;
import khora.engine.EventLog;
import khora.engine.LoggedEvent;
import khora.engine.Surface;
import khora.event.Action;
import khora.event.Actor;
import khora.event.Event;
import khora.event.Tuple;

/**
 * The Core ontology surface: makes sure the log starts with the core ontology's seed event. It
 * receives events but does nothing with them.
 */
public final class CoreOntologySurface implements Surface {

    private final Engine engine;
    private final Actor self;

    /** A surface that emits the seed through {@code engine}, as {@code self}. */
    public CoreOntologySurface(Engine engine, Actor self) {
        this.engine = engine;
        this.self = self;
    }

    /**
     * Emits {@link Core#seed} when {@code log} (the engine's log) is empty; does nothing when its
     * first event is the seed (its id and exactly its tuples).
     *
     * @throws IllegalStateException when the log's first event is not the seed
     */
    public void ensureSeeded(EventLog log) {
        List<LoggedEvent> first = log.readFrom(1);
        if (first.isEmpty()) {
            engine.emit(this, Core.seed(self));
        } else if (!isSeed(first.getFirst().event())) {
            throw new IllegalStateException(
                    "this log was written before this core ontology (or without it); delete it (Disposable log)");
        }
    }

    /** Whether {@code e} is the seed: its id, and an Assert of exactly {@link Core#seedTuples()}. */
    private static boolean isSeed(Event e) {
        return e.id().equals(Core.SEED_ID)
                && e.body().action() instanceof Action.Assert(List<Tuple> tuples)
                && tuples.equals(Core.seedTuples());
    }

    @Override
    public void receive(LoggedEvent e, Delivery d) {}
}
