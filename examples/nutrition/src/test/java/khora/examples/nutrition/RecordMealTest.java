package khora.examples.nutrition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import khora.cli.Cli;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** record-meal's exit codes and messages: like the CLI's, never a stack trace. */
class RecordMealTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-14T09:00:00Z"), ZoneOffset.UTC);
    private static final String[] OATS = {"Oats", "100", "2026-12-14T08:00:00Z"};

    @TempDir
    Path dir;

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    private int run(Path log, String... args) {
        return RecordMeal.run(args, log, CLOCK,
                new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8));
    }

    private String err() {
        return err.toString(StandardCharsets.UTF_8);
    }

    @Test
    void aBrokenLogExitsOneWithAMessage() throws IOException {
        Path log = dir.resolve("events.jsonl");
        Files.writeString(log, "not json\n");

        assertEquals(1, run(log, OATS));

        assertTrue(err().startsWith("record-meal: broken log " + log + ": "), err());
        assertFalse(err().contains("\tat "), err());
    }

    @Test
    void aLogThatCannotBeOpenedExitsTwoWithAMessage() {
        assertEquals(2, run(dir, OATS));

        assertTrue(err().startsWith("record-meal: "), err());
        assertTrue(err().contains(dir.toString()), err());
        assertFalse(err().contains("\tat "), err());
    }

    @Test
    void anIoFailureAfterTheLogIsOpenExitsOne() {
        Path log = dir.resolve("events.jsonl");
        Map<String, String> env = Map.of("KHORA_LOG", log.toString(), "KHORA_ACTOR", "Ic");
        PrintStream quiet = new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8);
        Cli cli = new Cli(env, CLOCK, quiet, quiet);
        assertEquals(0, cli.run("assert", "--file", Path.of("..", "upper.json").toString()));
        assertEquals(0, cli.run("assert", "--file", Path.of("ontology.json").toString()));

        int code = RecordMeal.run(OATS, log, CLOCK,
                new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8),
                (accessor, product, grams, at) -> {
                    throw new UncheckedIOException(new IOException("disk full"));
                });

        assertEquals(1, code);
        assertTrue(err().startsWith("record-meal: broken log " + log + ": "), err());
        assertFalse(err().contains("\tat "), err());
    }

    @Test
    void wrongArgumentsExitTwo() {
        assertEquals(2, run(dir.resolve("events.jsonl"), "Oats"));

        assertTrue(err().startsWith("usage: record-meal"), err());
    }
}
