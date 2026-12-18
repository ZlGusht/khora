package khora.event;

import java.time.Instant;
import java.util.Optional;

/** What a read asks for. */
public sealed interface Query permits Query.ByKind, Query.RelatedTo {

    /** Things of a kind, optionally those whose time attribute lies in {@code [from, to)}. */
    record ByKind(String kind, Optional<String> timeAttribute, Optional<Instant> from, Optional<Instant> to)
            implements Query {}

    /** Things whose attribute refers to the given thing. */
    record RelatedTo(String thingId, String attribute) implements Query {}
}
