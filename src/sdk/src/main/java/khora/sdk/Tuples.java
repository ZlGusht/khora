package khora.sdk;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import khora.event.Identity.Temp;
import khora.event.Tuple;
import khora.event.Value;
import khora.event.Value.Ref;

/**
 * Builds the tuples of one assert about new things. {@link #create} introduces a thing under a
 * temporary name; {@link #set} states an attribute of it. {@link #build} refuses tuples that name a
 * temp no {@code create} in this builder introduced, so the result is never a malformed assert.
 */
public final class Tuples {

    private final List<Tuple> tuples = new ArrayList<>();

    /** Adds a tuple creating the thing named {@code temp} (which starts with {@code _:}). */
    public Tuples create(String temp) {
        tuples.add(new Tuple(new Temp(temp), Optional.empty(), Optional.empty()));
        return this;
    }

    /** Adds a statement: the thing named {@code temp} has {@code attribute} = {@code v}. */
    public Tuples set(String temp, String attribute, Value v) {
        tuples.add(new Tuple(new Temp(temp), Optional.of(attribute), Optional.of(v)));
        return this;
    }

    /**
     * The tuples in the order they were added.
     *
     * @throws IllegalArgumentException when a temp name does not start with {@code _:}, is created
     *     twice, or is used by a {@code set} or a {@link Ref} without being created here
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
            requireCreated(created, ((Temp) t.identity()).name());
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
