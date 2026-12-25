package khora.ontology;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * What the {@link Checker} needs to know about the stored ontology and the stored things. Ids are
 * stored ids ({@code <event id>/<n>}); retracted statements do not count.
 */
public interface OntologyView {

    /** The ids the thing's live {@code type} statements refer to. */
    Set<String> typesOf(String thingId);

    /** The class and every class above it through {@code subClassOf}, transitively. */
    Set<String> superClassesOf(String classId);

    /** The ids of the Properties whose {@code label} is {@code label}. */
    List<String> propertiesNamed(String label);

    /** The class the property's {@code domain} refers to, if it has one. */
    Optional<String> domainOf(String propertyId);

    /** The class the property's {@code range} refers to, if it has one. */
    Optional<String> rangeOf(String propertyId);

    /** The property's {@code maxCount}, if it has one. */
    Optional<Integer> maxCountOf(String propertyId);

    /** The number of live statements of {@code attribute} on the thing. */
    int liveCount(String thingId, String attribute);

    /** Whether a thing with this id exists. */
    boolean isThing(String id);

    /** The thing and attribute of the live stored statement {@code statementId}, if there is one. */
    Optional<StatementRef> statementSubject(String statementId);

    /** The thing's live {@code label}, if it has one. */
    Optional<String> labelOf(String id);

    /** The ids of the Classes whose live {@code label} is {@code label}, in assert order. */
    List<String> classesNamed(String label);
}
