package khora.query.neo4j;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.TreeSet;
import khora.events.Assertion;
import khora.events.EventId;
import khora.events.Frontier;
import khora.events.Identity;
import khora.events.json.Json;

/**
 * A {@link Neo4jDatastore}'s content at one position of its log, as canonical JSON, one row per
 * line: each thing, then each statement. A datastore rebuilt from a snapshot and the log after it
 * equals one built from the start of the log (ADR-0XY decision 10).
 *
 * <p>Rows: {@code {"type": "entity" | "thing", "id"}} and {@code {"type": "statement", "statement",
 * "thing", "attribute", "value"}}, the value written as assertions write it.
 *
 * <p>Provisional: kept whole in memory and in one file; no compression, no checksum.
 *
 * @param position the last log position taken in
 * @param heads the heads of everything taken in, each with its log position; the last is at
 *     {@code position}
 * @param rows the rows, things first by id, then statements by identity
 */
public record Snapshot(long position, SortedMap<EventId, Long> heads, List<String> rows) {
    static final int VERSION = 3;

    public Snapshot {
        heads = new TreeMap<>(heads);
        new Neo4jDatastore.Progress(position, heads);
        rows = List.copyOf(rows);
        rows.forEach(Snapshot::check);
    }

    /** The frontier of everything taken in. */
    public Frontier at() {
        return new Frontier(new TreeSet<>(heads.keySet()));
    }

    /** Writes the snapshot to {@code file}: a header line, then one line per row. */
    public void write(Path file) throws IOException {
        var at = new ArrayList<Json>();
        heads.forEach((id, p) -> at.add(Json.Obj.of(Map.of("id", new Json.Str(id.value()), "position", new Json.Int(p)))));
        var header = Json.Obj.of(Map.of("type", new Json.Str("snapshot"), "version", new Json.Int(VERSION),
                "position", new Json.Int(position), "heads", new Json.Arr(at)));
        var lines = new ArrayList<String>(rows.size() + 1);
        lines.add(header.canonical());
        lines.addAll(rows);
        Files.write(file, lines, StandardCharsets.UTF_8);
    }

    /**
     * The snapshot {@link #write} wrote to {@code file}.
     *
     * @throws IllegalArgumentException if the file is not a snapshot of this version
     */
    public static Snapshot read(Path file) throws IOException {
        var lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        if (lines.isEmpty() || !(Json.parse(lines.get(0)) instanceof Json.Obj header)
                || !header.get("type").equals(Optional.of(new Json.Str("snapshot")))) {
            throw new IllegalArgumentException("the first line is not a snapshot header");
        }
        if (header.integer("version") != VERSION) {
            throw new IllegalArgumentException("snapshot version " + header.integer("version") + " is not " + VERSION);
        }
        members(header, Set.of("type", "version", "position", "heads"));
        var heads = new TreeMap<EventId, Long>();
        for (var h : header.arr("heads").items()) {
            if (!(h instanceof Json.Obj o)) {
                throw new IllegalArgumentException("a head is an event id with its position");
            }
            members(o, Set.of("id", "position"));
            heads.put(new EventId(o.str("id")), o.integer("position"));
        }
        return new Snapshot(header.integer("position"), heads, lines.subList(1, lines.size()));
    }

    /** The rows, parsed. */
    List<Json.Obj> parsed() {
        return rows.stream().map(r -> (Json.Obj) Json.parse(r)).toList();
    }

    /** Refuses a row that is not one {@link Neo4jDatastore} writes. */
    private static void check(String row) {
        if (!(Json.parse(row) instanceof Json.Obj o) || o.get("type").isEmpty()) {
            throw new IllegalArgumentException("a row is an object with a type");
        }
        switch (o.str("type")) {
            case "entity", "thing" -> {
                members(o, Set.of("type", "id"));
                new Identity(o.str("id"));
            }
            case "statement" -> {
                members(o, Set.of("type", "statement", "thing", "attribute", "value"));
                List.of("statement", "thing", "attribute").forEach(k -> new Identity(o.str(k)));
                Assertion.valueOf(o.obj("value"));
            }
            default -> throw new IllegalArgumentException("unknown row type " + o.str("type"));
        }
    }

    private static void members(Json.Obj o, Set<String> keys) {
        if (!o.members().keySet().equals(keys)) {
            throw new IllegalArgumentException("an object with the members " + keys + " has " + o.members().keySet());
        }
    }
}
