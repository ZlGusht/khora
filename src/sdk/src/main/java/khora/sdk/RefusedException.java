package khora.sdk;

import java.util.List;
import java.util.OptionalInt;
import khora.ontology.Refusal;

/** An assert the ontology refuses; nothing of it, nor of the group it is in, was emitted. */
public final class RefusedException extends RuntimeException {

    private final transient List<Refusal> refusals;
    private final OptionalInt draft;

    /** A refused single assert; {@link #draft()} is empty. */
    public RefusedException(List<Refusal> refusals) {
        this(OptionalInt.empty(), refusals);
    }

    /** A refused group: the draft at index {@code draft} (from 0) broke the ontology. */
    public RefusedException(int draft, List<Refusal> refusals) {
        this(OptionalInt.of(draft), refusals);
    }

    private RefusedException(OptionalInt draft, List<Refusal> refusals) {
        super(message(draft, refusals));
        this.refusals = List.copyOf(refusals);
        this.draft = draft;
    }

    public List<Refusal> refusals() {
        return refusals;
    }

    /** The index of the refused draft in its group; empty for a single assert. */
    public OptionalInt draft() {
        return draft;
    }

    private static String message(OptionalInt draft, List<Refusal> refusals) {
        StringBuilder sb = new StringBuilder("refused:");
        draft.ifPresent(i -> sb.append(" draft ").append(i).append(':'));
        for (Refusal r : refusals) {
            sb.append("\n  tuple ").append(r.tupleIndex()).append(": ").append(r.reason());
        }
        return sb.toString();
    }
}
