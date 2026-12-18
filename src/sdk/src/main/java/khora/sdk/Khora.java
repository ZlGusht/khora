package khora.sdk;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.LongSupplier;
import khora.engine.Delivery;
import khora.engine.Engine;
import khora.engine.LoggedEvent;
import khora.engine.Surface;
import khora.event.Action;
import khora.event.Action.Answer;
import khora.event.Actor;
import khora.event.Emitted;
import khora.event.Event;
import khora.event.EventId;
import khora.event.Query;
import khora.event.Result;
import khora.event.Tuple;

/**
 * What callers use to assert and query through the engine, as one actor. Every assert and every
 * query is a logged event; a query's result is the logged Answer to its logged Read.
 *
 * <p>Khora does not register itself: the caller registers it, usually from
 * {@code engine.lastPosition() + 1}, after the surface that answers reads. It ignores every event
 * except the Answer to the Read it is waiting on.
 */
public final class Khora implements Surface {

    private final Engine engine;
    private final Actor actor;
    private final Clock clock;

    /** The id of the Read a running query waits on; null when none is running. */
    private EventId waitingOn;

    /** The Answer's result to {@link #waitingOn}, once it arrived. */
    private Result answer;

    /** The position the answering surface has reached; {@link #query} checks {@code atLeastPosition} against it. */
    private final LongSupplier appliedPosition;

    /** Checks {@code atLeastPosition} against the engine's last position. */
    public Khora(Engine engine, Actor actor, Clock clock) {
        this(engine, actor, clock, engine::lastPosition);
    }

    /**
     * Checks {@code atLeastPosition} against {@code appliedPosition}: the position up to which the
     * surface that answers reads has applied the log (for the graph, {@code GraphSurface::appliedPosition}).
     */
    public Khora(Engine engine, Actor actor, Clock clock, LongSupplier appliedPosition) {
        this.engine = engine;
        this.actor = actor;
        this.clock = clock;
        this.appliedPosition = appliedPosition;
    }

    /** Emits an assert of {@code tuples} by this actor; {@code occurred} is when what it says happened. */
    public Receipt assertTuples(List<Tuple> tuples, Optional<Instant> occurred) {
        LoggedEvent logged = engine.emit(this, new Event(
                EventId.next(),
                Optional.empty(),
                Optional.empty(),
                occurred,
                new Emitted(actor, new Action.Assert(List.copyOf(tuples)))));
        return new Receipt(logged.event().id(), logged.position());
    }

    /**
     * Emits a Read of {@code q} and returns the result of its Answer.
     *
     * @param atLeastPosition the answering surface must have applied the log up to this position
     *     first (for reading one's own writes)
     * @throws IllegalStateException when the applied position is behind {@code atLeastPosition}, or
     *     when no Answer to the Read arrived while it was emitted
     */
    public Result query(Query q, long atLeastPosition) {
        long applied = appliedPosition.getAsLong();
        if (applied < atLeastPosition) {
            throw new IllegalStateException(
                    "the log is applied up to position " + applied + ", query needs at least " + atLeastPosition);
        }
        EventId read = EventId.next();
        waitingOn = read;
        answer = null;
        try {
            engine.emit(this, new Event(
                    read, Optional.empty(), Optional.empty(), Optional.empty(), new Emitted(actor, new Action.Read(q))));
            if (answer == null) {
                throw new IllegalStateException("no answer to read " + read);
            }
            return answer;
        } finally {
            waitingOn = null;
            answer = null;
        }
    }

    @Override
    public void receive(LoggedEvent e, Delivery d) {
        Event event = e.event();
        if (waitingOn != null
                && answer == null
                && event.body().action() instanceof Answer a
                && event.trigger().equals(Optional.of(waitingOn))) {
            answer = a.result();
        }
    }
}
