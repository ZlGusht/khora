package khora.engine;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import khora.event.Event;

/**
 * The event bus: logs each emitted event first, then hands it to every other registered surface.
 * It never looks inside an event's action. Synchronous and single-threaded: a surface may emit from
 * inside {@code receive}, and that event is logged and delivered before the outer emit returns.
 */
public final class Engine {

    private final EventLog log;
    private final Clock clock;
    private final List<Surface> surfaces = new ArrayList<>();

    public Engine(EventLog log, Clock clock) {
        this.log = log;
        this.clock = clock;
    }

    /**
     * Stamps the event's recorded time from the clock, appends it to the log, then delivers it
     * {@link Delivery#LIVE} to every registered surface except {@code from}, which need not be
     * registered.
     */
    public LoggedEvent emit(Surface from, Event e) {
        Event stamped = e.withRecorded(clock.instant());
        LoggedEvent logged = new LoggedEvent(log.append(stamped), stamped);
        // A copy, so a surface that registers during delivery does not change the list being walked;
        // it already got this event as catch-up, since the event was logged before delivery.
        for (Surface s : List.copyOf(surfaces)) {
            if (s != from) {
                s.receive(logged, Delivery.LIVE);
            }
        }
        return logged;
    }

    /**
     * Delivers the log from {@code fromPosition} on to {@code s} as {@link Delivery#CATCH_UP}, then
     * adds {@code s} for live delivery.
     */
    public void register(Surface s, long fromPosition) {
        for (LoggedEvent e : log.readFrom(fromPosition)) {
            s.receive(e, Delivery.CATCH_UP);
        }
        surfaces.add(s);
    }

    /** The position of the last logged event; 0 when nothing has been logged. */
    public long lastPosition() {
        return log.lastPosition();
    }
}
