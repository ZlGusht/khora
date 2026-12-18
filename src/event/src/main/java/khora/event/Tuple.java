package khora.event;

import java.util.Optional;

/**
 * One asserted fact: a thing, an attribute and a value. A tuple with empty attribute and value
 * creates the thing named by its identity.
 */
public record Tuple(Identity identity, Optional<String> attribute, Optional<Value> value) {}
