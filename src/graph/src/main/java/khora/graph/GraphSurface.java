package khora.graph;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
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
 *
 * <p>An assert the graph cannot apply (an unknown temp name, thing or statement, half a statement)
 * is logged all the same: the log refuses only malformed events, and meaning is the graph's concern.
 * The graph skips such an assert whole, as if it had no effect, and records it in {@link #refused}.
 * Replay skips the same asserts every time.
 */
public final class GraphSurface implements Surface {

    private final Graph g;
    private final Engine engine;
    private final Actor self;
    private final Map<EventId, String> refused = new LinkedHashMap<>();

    /** The position up to which this surface has seen every event (applied, skipped or answered); 0 before any. */
    private long appliedPosition;

    public GraphSurface(Graph g, Engine engine, Actor self) {
        this.g = g;
        this.engine = engine;
        this.self = self;
    }

    @Override
    public void receive(LoggedEvent e, Delivery d) {
        Event event = e.event();
        // Only a next event moves it: after a line this surface never received (another process
        // appended it), it stays before that line, so an answer never claims a position it did not see.
        if (e.position() == appliedPosition + 1) {
            appliedPosition = e.position();
        }
        switch (event.body().action()) {
            case Assert a -> {
                try {
                    g.apply(event);
                } catch (IllegalArgumentException refusal) {
                    // apply checks the whole assert before changing anything, so the graph is untouched.
                    refused.put(event.id(), refusal.getMessage());
                }
            }
            case Read r -> {
                if (d == Delivery.LIVE) {
                    LoggedEvent answer = engine.emit(this, new Event(
                            EventId.next(),
                            Optional.of(event.id()),
                            Optional.empty(),
                            Optional.empty(),
                            new Emitted(self, g.answer(r.query(), appliedPosition))));
                    // The engine does not deliver the answer back here; count it as seen when nothing lies between.
                    if (answer.position() == appliedPosition + 1) {
                        appliedPosition = answer.position();
                    }
                }
            }
            case Answer a -> {}
        }
    }

    /** The asserts this surface skipped, in log order: event id to why the graph refused it. Read-only. */
    public Map<EventId, String> refused() {
        return Collections.unmodifiableMap(refused);
    }

    /**
     * The position up to which the graph has seen the log: every event at or before it has been
     * applied, skipped as refused, or answered. The engine's last position can be ahead of it, for
     * example when another process appended to the log since this surface caught up.
     */
    public long appliedPosition() {
        return appliedPosition;
    }
}
