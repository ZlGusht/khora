package khora.event;

/** One stored statement: thing {@code subject} has {@code value} under {@code attribute}; {@code id} is its tuple id. */
public record Statement(String id, String subject, String attribute, Value value) {}
