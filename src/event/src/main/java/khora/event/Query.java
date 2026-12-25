package khora.event;

import java.time.Instant;
import java.util.Optional;

/** What a read asks for. */
public sealed interface Query permits Query.ByType, Query.RelatedTo {

    /**
     * Things with {@code classId} among the classes of their types (so instances of its subclasses
     * too), optionally only those {@code member_of} {@code scopeId}, and optionally those whose time
     * attribute lies in {@code [from, to)}. Ids are stored thing ids.
     */
    record ByType(
            String classId,
            Optional<String> scopeId,
            Optional<String> timeAttribute,
            Optional<Instant> from,
            Optional<Instant> to)
            implements Query {}

    /** Things whose attribute refers to the given thing. */
    record RelatedTo(String thingId, String attribute) implements Query {}
}
