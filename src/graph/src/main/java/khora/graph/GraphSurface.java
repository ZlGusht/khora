package khora.graph;

import java.util.Optional;
import khora.engine.Delivery;
import khora.engine.Engine;
import khora.engine.LoggedEvent;
import khora.engine.Surface;
import khora.event.Action.Answer;
import khora.event.Action.Assert;
import khora.event.Action.Read;
import khora.event.Actor;
import khora.event.Emitted;
import khora.event.Event;
import khora.event.EventId;

/**
 * The graph on the bus: applies every assert, live or caught up, and answers live reads. A read
 * replayed on catch-up was answered when it happened, so it gets no new answer. Answers are ignored.
 */
public final class GraphSurface implements Surface {

    private final Graph g;
    private final Engine engine;
    private final Actor self;

    public GraphSurface(Graph g, Engine engine, Actor self) {
        this.g = g;
        this.engine = engine;
        this.self = self;
    }

    @Override
    public void receive(LoggedEvent e, Delivery d) {
        Event event = e.event();
        switch (event.body().action()) {
            case Assert a -> g.apply(event);
            case Read r -> {
                if (d == Delivery.LIVE) {
                    engine.emit(this, new Event(
                            EventId.next(),
                            Optional.of(event.id()),
                            Optional.empty(),
                            Optional.empty(),
                            new Emitted(self, new Answer(g.query(r.query())))));
                }
            }
            case Answer a -> {}
        }
    }
}
