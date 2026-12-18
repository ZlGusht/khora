package khora.event;

import java.time.Instant;
import java.util.Optional;

/**
 * One event: its id, the event that triggered it, when the log recorded it, when what it says
 * happened, and what was emitted.
 */
public record Event(
        EventId id, Optional<EventId> trigger, Optional<Instant> recorded, Optional<Instant> occurred, Emitted body) {

    /** This event with its recorded time set. */
    public Event withRecorded(Instant at) {
        return new Event(id, trigger, Optional.of(at), occurred, body);
    }
}
