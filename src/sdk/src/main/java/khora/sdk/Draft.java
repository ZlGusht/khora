package khora.sdk;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import khora.event.Tuple;

/**
 * One assert of a group given to {@link Khora#assertAll}: its tuples, and when what it says
 * happened. Temp names are local to the draft.
 */
public record Draft(List<Tuple> tuples, Optional<Instant> occurred) {

    public Draft {
        tuples = List.copyOf(tuples);
    }
}
