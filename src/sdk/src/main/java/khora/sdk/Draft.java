package khora.sdk;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import khora.event.Tuple;

/**
 * One assert of a group given to {@link Khora#assertAll}: its tuples, and when what it says
 * happened ({@code Optional.empty()} when not known; never null). Temp names are local to the
 * draft. On a checked handle, a stored id may be the identity of tuples in only one draft of a
 * group, and a draft cannot refer to a thing another draft of the group creates.
 */
public record Draft(List<Tuple> tuples, Optional<Instant> occurred) {

    public Draft {
        tuples = List.copyOf(tuples);
        Objects.requireNonNull(occurred, "occurred");
    }
}
