package khora.ontology;

import java.util.List;
import khora.engine.Delivery;
import khora.engine.Engine;
import khora.engine.EventLog;
import khora.engine.LoggedEvent;
import khora.engine.Surface;
import khora.event.Actor;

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
     * first event is the seed.
     *
     * @throws IllegalStateException when the log's first event is not the seed
     */
    public void ensureSeeded(EventLog log) {
        List<LoggedEvent> first = log.readFrom(1);
        if (first.isEmpty()) {
            engine.emit(this, Core.seed(self));
        } else if (!first.getFirst().event().id().equals(Core.SEED_ID)) {
            throw new IllegalStateException(
                    "this log was written before the core ontology; delete it (Disposable log)");
        }
    }

    @Override
    public void receive(LoggedEvent e, Delivery d) {}
}
