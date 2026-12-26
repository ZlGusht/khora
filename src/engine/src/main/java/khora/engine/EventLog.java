package khora.engine;

import java.util.List;
import khora.event.Event;

/** Where the engine keeps every event, in order. Positions start at 1. */
public interface EventLog {

    /** Appends the event and returns its position. */
    long append(Event e);

    /**
     * Appends the events in order and returns the position of the first; their positions are
     * consecutive. An empty list appends nothing and returns {@code lastPosition() + 1}. This default
     * appends one by one; a log may write the whole group at once.
     */
    default long appendAll(List<Event> events) {
        if (events.isEmpty()) {
            return lastPosition() + 1;
        }
        long first = append(events.getFirst());
        for (Event e : events.subList(1, events.size())) {
            append(e);
        }
        return first;
    }

    /** The events at {@code position} and after, in order. */
    List<LoggedEvent> readFrom(long position);

    /** The position of the last event; 0 when the log is empty. */
    long lastPosition();
}
