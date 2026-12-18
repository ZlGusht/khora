package khora.sdk;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import khora.event.Identity;
import khora.event.Identity.Id;
import khora.event.Identity.Temp;
import khora.event.Tuple;
import khora.event.Value;
import khora.event.Value.Ref;
import khora.event.Value.Text;

/**
 * Builds the tuples of one assert. {@link #create} introduces a new thing under a temporary name;
 * {@link #set} states an attribute of a new thing (its temp name) or of a stored thing (its
 * {@link Id}); {@link #retract} hides a stored statement. A value is replaced by retracting the old
 * statement and setting a new one.
 *
 * <p>{@link #build} refuses tuples that name a temp no {@code create} in this builder introduced,
 * and {@code retracted} on a temp. It does not check stored ids: only the graph knows them.
 */
public final class Tuples {

    /** The attribute that retracts the stored statement its tuple's identity names. */
    public static final String RETRACTED = "retracted";

    private final List<Tuple> tuples = new ArrayList<>();

    /** Adds a tuple creating the thing named {@code temp} (which starts with {@code _:}). */
    public Tuples create(String temp) {
        tuples.add(new Tuple(new Temp(temp), Optional.empty(), Optional.empty()));
        return this;
    }

    /** Adds a statement: the new thing named {@code temp} has {@code attribute} = {@code v}. */
    public Tuples set(String temp, String attribute, Value v) {
        return set(new Temp(temp), attribute, v);
    }

    /** Adds a statement: the thing {@code subject} (a temp created here, or a stored id) has {@code attribute} = {@code v}. */
    public Tuples set(Identity subject, String attribute, Value v) {
        tuples.add(new Tuple(subject, Optional.of(attribute), Optional.of(v)));
        return this;
    }

    /** Adds a tuple retracting the stored statement {@code statementId} ({@code <event id>/<n>}). */
    public Tuples retract(String statementId) {
        return set(new Id(statementId), RETRACTED, new Text("true"));
    }

    /**
     * The tuples in the order they were added.
     *
     * @throws IllegalArgumentException when a temp name does not start with {@code _:}, is created
     *     twice, is used by a {@code set} or a {@link Ref} without being created here, or is the
     *     identity of a {@code retracted} tuple (only a stored statement can be retracted)
     */
    public List<Tuple> build() {
        Set<String> created = new HashSet<>();
        for (Tuple t : tuples) {
            if (t.attribute().isEmpty()) {
                String name = ((Temp) t.identity()).name();
                if (!name.startsWith("_:")) {
                    throw new IllegalArgumentException("temp name must start with _: : " + name);
                }
                if (!created.add(name)) {
                    throw new IllegalArgumentException("temp created twice: " + name);
                }
            }
        }
        for (Tuple t : tuples) {
            if (t.identity() instanceof Temp temp) {
                if (t.attribute().orElse("").equals(RETRACTED)) {
                    throw new IllegalArgumentException(
                            "retracted names a stored statement, not the new thing " + temp.name());
                }
                requireCreated(created, temp.name());
            }
            if (t.value().orElse(null) instanceof Ref(Temp target)) {
                requireCreated(created, target.name());
            }
        }
        return List.copyOf(tuples);
    }

    private static void requireCreated(Set<String> created, String name) {
        if (!created.contains(name)) {
            throw new IllegalArgumentException("temp not created in this assert: " + name);
        }
    }
}
