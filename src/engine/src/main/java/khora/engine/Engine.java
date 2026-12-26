package khora.engine;

import java.time.Clock;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import khora.event.Event;

/**
 * The event bus: logs each emitted event first, then hands it to every other registered surface.
 * It never looks inside an event's action.
 *
 * <p>Synchronous and single-threaded. Logging happens at once; live delivery goes through a FIFO
 * queue that only the outermost {@link #emit} or {@link #register} drains. So every surface receives
 * live events in log order, the same order a catch-up replays. A surface may emit or register from
 * inside {@code receive}: a nested emit returns its logged event before that event is delivered, and
 * the outermost call delivers it before it returns.
 */
public final class Engine {

    /** A registered surface and the last position its catch-up covered; it gets later events live. */
    private record Registered(Surface surface, long caughtUpTo) {}

    /** A logged event waiting for live delivery, and the surface that emitted it. */
    private record Pending(LoggedEvent event, Surface from) {}

    private final EventLog log;
    private final Clock clock;
    private final List<Registered> surfaces = new ArrayList<>();
    private final Queue<Pending> queue = new ArrayDeque<>();
    private boolean draining;

    public Engine(EventLog log, Clock clock) {
        this.log = log;
        this.clock = clock;
    }

    /**
     * Stamps the event's recorded time from the clock and appends it to the log. The event is then
     * delivered {@link Delivery#LIVE} to every registered surface except {@code from}, which need not
     * be registered: before this call returns, or, when called from inside delivery, before the
     * outermost call returns.
     */
    public LoggedEvent emit(Surface from, Event e) {
        Event stamped = e.withRecorded(clock.instant());
        LoggedEvent logged = new LoggedEvent(log.append(stamped), stamped);
        queue.add(new Pending(logged, from));
        if (!draining) {
            drain();
        }
        return logged;
    }

    /**
     * As {@link #emit} for each event, in order, but the group is appended to the log at once with
     * {@link EventLog#appendAll} before any of it is delivered. Returns the logged events, at
     * consecutive positions. An empty list appends and delivers nothing.
     */
    public List<LoggedEvent> emitAll(Surface from, List<Event> events) {
        if (events.isEmpty()) {
            return List.of();
        }
        List<Event> stamped = events.stream().map(e -> e.withRecorded(clock.instant())).toList();
        long first = log.appendAll(stamped);
        List<LoggedEvent> logged = new ArrayList<>(stamped.size());
        for (int i = 0; i < stamped.size(); i++) {
            LoggedEvent l = new LoggedEvent(first + i, stamped.get(i));
            logged.add(l);
            queue.add(new Pending(l, from));
        }
        if (!draining) {
            drain();
        }
        return List.copyOf(logged);
    }

    /**
     * Delivers the log from {@code fromPosition} on to {@code s} as {@link Delivery#CATCH_UP}, then
     * adds {@code s} for live delivery. Events logged during the catch-up, by {@code s} or anyone
     * else, reach {@code s} live (except its own), with no gap and no duplicate.
     */
    public void register(Surface s, long fromPosition) {
        boolean outermost = !draining;
        draining = true;
        try {
            long caughtUpTo = log.lastPosition();
            for (LoggedEvent e : log.readFrom(fromPosition)) {
                s.receive(e, Delivery.CATCH_UP);
            }
            surfaces.add(new Registered(s, caughtUpTo));
        } finally {
            draining = !outermost;
        }
        if (outermost) {
            drain();
        }
    }

    /** The position of the last logged event; 0 when nothing has been logged. */
    public long lastPosition() {
        return log.lastPosition();
    }

    private void drain() {
        draining = true;
        try {
            Pending p;
            while ((p = queue.poll()) != null) {
                // A copy, so a surface registering during delivery does not change the list being walked.
                for (Registered r : List.copyOf(surfaces)) {
                    // Events up to caughtUpTo were in that surface's catch-up snapshot, if fromPosition reached them.
                    if (r.surface() != p.from() && p.event().position() > r.caughtUpTo()) {
                        r.surface().receive(p.event(), Delivery.LIVE);
                    }
                }
            }
        } finally {
            draining = false;
        }
    }
}
