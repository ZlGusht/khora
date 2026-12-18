package khora.sdk;

import khora.event.EventId;

/** What an assert left in the log: the event's id and its position. */
public record Receipt(EventId id, long position) {}
