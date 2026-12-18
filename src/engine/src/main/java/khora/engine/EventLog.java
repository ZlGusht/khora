package khora.engine;

import java.util.List;
import khora.event.Event;

/** Where the engine keeps every event, in order. Positions start at 1. */
public interface EventLog {

    /** Appends the event and returns its position. */
    long append(Event e);

    /** The events at {@code position} and after, in order. */
    List<LoggedEvent> readFrom(long position);

    /** The position of the last event; 0 when the log is empty. */
    long lastPosition();
}
