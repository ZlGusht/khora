package khora.codegen;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * {@code codegen --out <dir> --package <pkg> <ontology.json>...}: reads the core list and the
 * ontology files in order, and writes the types of the last file's classes under
 * {@code <dir>/<pkg as folders>}.
 */
public final class Main {

    private static final String USAGE = "usage: codegen --out DIR --package PKG ONTOLOGY.json...";

    private Main() {}

    public static void main(String[] args) {
        try {
            run(args);
        } catch (IllegalArgumentException | UncheckedIOException e) {
            System.err.println("codegen: " + e.getMessage());
            System.exit(2);
        }
    }

    /**
     * Generates and writes the sources.
     *
     * @throws IllegalArgumentException on bad arguments or an ontology the generator cannot read
     * @throws UncheckedIOException when a file cannot be read or written
     */
    static void run(String... args) {
        String out = null;
        String pkg = null;
        List<Path> files = new ArrayList<>();
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--out" -> out = value(args, ++i);
                case "--package" -> pkg = value(args, ++i);
                default -> files.add(Path.of(args[i]));
            }
        }
        if (out == null || pkg == null || files.isEmpty()) {
            throw new IllegalArgumentException(USAGE);
        }
        Path dir = Path.of(out).resolve(pkg.replace('.', '/'));
        Map<String, String> sources = Generator.generate(pkg, files);
        try {
            Files.createDirectories(dir);
            for (Map.Entry<String, String> e : sources.entrySet()) {
                Files.writeString(dir.resolve(e.getKey() + ".java"), e.getValue());
            }
        } catch (IOException e) {
            throw new UncheckedIOException("cannot write " + dir, e);
        }
    }

    private static String value(String[] args, int i) {
        if (i >= args.length) {
            throw new IllegalArgumentException(USAGE);
        }
        return args[i];
    }
}
