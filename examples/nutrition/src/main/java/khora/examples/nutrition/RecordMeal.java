package khora.examples.nutrition;

import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import khora.log.file.FileEventLog;
import khora.log.file.LogFormatException;
import khora.ontology.Refusal;
import khora.sdk.Receipt;
import khora.sdk.RefusedException;

/**
 * {@code record-meal PRODUCT GRAMS EATEN_AT}: records one meal through the {@link MealAccessor} on
 * the log at {@code KHORA_LOG} (default {@code ~/.khora/events.jsonl}), and prints
 * {@code <event id> <position>} and {@code meal <meal id>}. Exit codes as the CLI's: 0 success, 2 a
 * user error, a refusal or a log that cannot be opened, 1 a broken log (a malformed line) or the
 * file failing to read or write.
 */
public final class RecordMeal {

    private RecordMeal() {}

    public static void main(String[] args) {
        System.exit(run(args, logPath(), Clock.systemDefaultZone(), System.out, System.err));
    }

    /** Records the meal {@code args} name on {@code log}; returns the exit code. */
    static int run(String[] args, Path log, Clock clock, PrintStream out, PrintStream err) {
        return run(args, log, clock, out, err, MealAccessor::record);
    }

    /** The recording step; a test stands in for it to fail after the log is open. */
    @FunctionalInterface
    interface Recorder {
        Receipt record(MealAccessor accessor, String product, BigDecimal grams, Instant eatenAt);
    }

    /** As above; {@code recorder} makes the meal once the log is open. */
    static int run(String[] args, Path log, Clock clock, PrintStream out, PrintStream err, Recorder recorder) {
        if (args.length != 3) {
            err.println("usage: record-meal PRODUCT GRAMS EATEN_AT (ISO-8601, for example 2026-12-14T08:00:00Z)");
            return 2;
        }
        try {
            BigDecimal grams = new BigDecimal(args[1]);
            Instant eatenAt = Instant.parse(args[2]);
            FileEventLog file;
            try {
                file = new FileEventLog(log);
            } catch (UncheckedIOException e) {
                err.println("record-meal: the log " + log + " cannot be used: " + e.getMessage());
                return 2;
            }
            MealAccessor accessor = MealAccessor.open(file, clock);
            Receipt r = recorder.record(accessor, args[0], grams, eatenAt);
            out.println(r.id() + " " + r.position());
            out.println("meal " + MealAccessor.mealId(r));
            return 0;
        } catch (RefusedException e) {
            for (Refusal refusal : e.refusals()) {
                err.println("record refused: tuple " + refusal.tupleIndex() + ": " + refusal.reason());
            }
            return 2;
        } catch (LogFormatException e) {
            err.println("record-meal: broken log " + log + ": " + e.getMessage());
            return 1;
        } catch (UncheckedIOException e) {
            err.println("record-meal: broken log " + log + ": " + e.getMessage());
            return 1;
        } catch (IllegalStateException | IllegalArgumentException | java.time.DateTimeException e) {
            err.println("record-meal: " + e.getMessage());
            return 2;
        }
    }

    private static Path logPath() {
        String path = System.getenv("KHORA_LOG");
        if (path == null || path.isBlank()) {
            return Path.of(System.getProperty("user.home"), ".khora", "events.jsonl");
        }
        return Path.of(path);
    }
}
