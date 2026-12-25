package khora.ontology;

/** The thing a stored statement is about, and its attribute. */
public record StatementRef(String thingId, String attribute) {}
