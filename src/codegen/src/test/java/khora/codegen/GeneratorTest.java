package khora.codegen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GeneratorTest {

    private static final String PKG = "test.types";

    @Test
    void generatesSettersFromDomain() {
        Map<String, String> sources = Generator.generate(PKG, List.of(resource("base.json"), resource("two-classes.json")));

        // Thing comes from an earlier file: only the last file's classes are generated.
        assertEquals(Set.of("Meal", "Box", "Types"), sources.keySet());
        String meal = sources.get("Meal");
        assertTrue(meal.contains("grams(java.math.BigDecimal"), meal);
        assertTrue(meal.contains("eatenAt(java.time.Instant"), meal);
        assertTrue(meal.contains("packedIn(Box"), meal);
        assertTrue(meal.contains("packedIn(String"), meal);
        assertFalse(meal.contains("weight("), meal);
        String box = sources.get("Box");
        assertTrue(box.contains("weight(java.math.BigDecimal"), box);
        assertFalse(box.contains("grams("), box);
        assertFalse(box.contains("note("), box);
    }

    @Test
    void inheritsSettersFromSuperclassesAndDomainlessProperties() {
        String meal = Generator.generate(PKG, List.of(resource("base.json"), resource("two-classes.json"))).get("Meal");

        assertTrue(meal.contains("note(String"), meal);
        assertTrue(meal.contains("label(String"), meal);
        assertTrue(meal.contains("memberOf(String"), meal);
        // type is stated by create, never by a setter.
        assertFalse(meal.contains(" type("), meal);
        assertTrue(meal.contains("static Meal create(khora.sdk.Tuples t, String temp, Types types)"), meal);
    }

    @Test
    void typesBindsEveryGeneratedClassByLabel() {
        String types = Generator.generate(PKG, List.of(resource("base.json"), resource("two-classes.json"))).get("Types");

        assertTrue(types.contains("static Types bind(khora.ontology.OntologyView view)"), types);
        assertTrue(types.contains("\"Meal\""), types);
        assertTrue(types.contains("\"Box\""), types);
        assertFalse(types.contains("\"Thing\""), types);
    }

    @Test
    void unknownClassLabelIsAnError() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> Generator.generate(PKG, List.of(resource("unknown-class.json"))));

        assertTrue(e.getMessage().contains("Nowhere"), e.getMessage());
    }

    @Test
    void mainWritesOneFilePerClassUnderThePackage(@TempDir Path out) throws IOException {
        Main.run("--out", out.toString(), "--package", PKG,
                resource("base.json").toString(), resource("two-classes.json").toString());

        Path dir = out.resolve("test/types");
        assertTrue(Files.readString(dir.resolve("Meal.java")).contains("\npackage test.types;\n"));
        assertTrue(Files.exists(dir.resolve("Box.java")));
        assertTrue(Files.exists(dir.resolve("Types.java")));
    }

    private static Path resource(String name) {
        try {
            return Path.of(GeneratorTest.class.getResource("/" + name).toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }
}
