package khora.event;

import java.util.Optional;

/** Finds a stored statement by its id, retracted or not, so an answer's ids can be read back. */
public interface Statements {

    /** The statement with this id; empty when none is stored. */
    Optional<Statement> statement(String id);
}
