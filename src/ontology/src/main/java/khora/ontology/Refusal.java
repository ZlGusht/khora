package khora.ontology;

/** Why the tuple at {@code tupleIndex} of an assert breaks the ontology. */
public record Refusal(int tupleIndex, String reason) {}
