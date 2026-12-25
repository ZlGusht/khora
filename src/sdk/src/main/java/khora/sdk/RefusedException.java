package khora.sdk;

import java.util.List;
import khora.ontology.Refusal;

/** An assert the ontology refuses; nothing of it was emitted. */
public final class RefusedException extends RuntimeException {

    private final transient List<Refusal> refusals;

    public RefusedException(List<Refusal> refusals) {
        super(message(refusals));
        this.refusals = List.copyOf(refusals);
    }

    public List<Refusal> refusals() {
        return refusals;
    }

    private static String message(List<Refusal> refusals) {
        StringBuilder sb = new StringBuilder("refused:");
        for (Refusal r : refusals) {
            sb.append("\n  tuple ").append(r.tupleIndex()).append(": ").append(r.reason());
        }
        return sb.toString();
    }
}
