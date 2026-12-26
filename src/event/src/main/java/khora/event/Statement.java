package khora.event;

/**
 * One stored statement: thing {@code subject} has {@code value} under {@code attribute}; {@code id}
 * is its tuple id. A stored ref holds an {@code Id}, never a temp name.
 */
public record Statement(String id, String subject, String attribute, Value value) {}
