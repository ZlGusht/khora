package khora.engine;

import khora.event.Event;

/** An event as the log holds it: its position (from 1) and the event. */
public record LoggedEvent(long position, Event event) {}
