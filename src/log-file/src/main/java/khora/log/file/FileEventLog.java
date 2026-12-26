package khora.log.file;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import khora.engine.EventLog;
import khora.engine.LoggedEvent;
import khora.event.Event;
import khora.event.EventJson;

/**
 * An event log kept in one file: one JSON line per event, {@code {"v":2,"event":{…}}}, where the
 * event is the object {@link EventJson} writes. A position is the line number, from 1; it is not
 * stored in the line.
 *
 * <p>Several processes may use the same file. Appends hold an exclusive lock on the file, write one
 * line (or, for {@link #appendAll}, all the group's lines in one write) and force it to disk. Reads
 * hold a shared lock, so they never see half of a line being written.
 *
 * <p>Each instance remembers how far it has counted: {@code knownBytes}, the offset just after the
 * last newline it has seen, and {@code knownLines}, the number of lines up to there. Under the lock
 * it compares this with the file's size and counts only the bytes past {@code knownBytes}, so an
 * append does not read the file. A file smaller than {@code knownBytes} is refused. All offsets
 * and counts are {@code long}.
 */
public final class FileEventLog implements EventLog {

    /** The version every line carries. */
    static final int VERSION = 2;

    /** Size of the chunks the file is read in. */
    private static final int CHUNK = 64 * 1024;

    /** Same number handling as {@link EventJson}, so numbers keep their exact digits. */
    private static final ObjectMapper MAPPER = EventJson.mapperBuilder()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    private final Path file;

    /** Offset just after the last newline this instance has counted; guarded by {@code this}. */
    private long knownBytes;

    /** Number of lines in {@code [0, knownBytes)}; guarded by {@code this}. */
    private long knownLines;

    /** Bytes read to count lines past {@code knownBytes}; a test seam, see {@link #bytesReadForCounting()}. */
    private long bytesReadForCounting;

    /** Times this instance has forced the file to disk; a test seam, see {@link #forces()}. */
    private long forces;

    /** Opens the log at {@code file}, creating its parent folders and the file when missing. */
    public FileEventLog(Path file) {
        this.file = file;
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            try (FileChannel ignored = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
                // created if missing; nothing to write
            }
        } catch (IOException e) {
            throw new UncheckedIOException("cannot open event log " + file, e);
        }
    }

    @Override
    public synchronized long append(Event e) {
        return write(line(e), 1);
    }

    /**
     * Appends the events under one exclusive lock, with one write of all their lines and one force.
     * An empty list writes nothing and returns {@code lastPosition() + 1}.
     */
    @Override
    public synchronized long appendAll(List<Event> events) {
        if (events.isEmpty()) {
            return lastPosition() + 1;
        }
        ByteArrayOutputStream lines = new ByteArrayOutputStream();
        for (Event e : events) {
            lines.writeBytes(line(e));
        }
        return write(lines.toByteArray(), events.size());
    }

    private static byte[] line(Event e) {
        return ("{\"v\":" + VERSION + ",\"event\":" + EventJson.write(e) + "}\n").getBytes(StandardCharsets.UTF_8);
    }

    private long write(byte[] bytes, long count) {
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ, StandardOpenOption.WRITE);
                FileLock lock = channel.lock()) {
            return writeLines(channel, bytes, count);
        } catch (IOException ex) {
            throw new UncheckedIOException("cannot append to event log " + file, ex);
        }
    }

    /**
     * Appends {@code count} whole lines, given as {@code bytes}, under the exclusive lock the caller
     * holds, forces them to disk and returns the position of the first. Refuses, writing nothing,
     * when the file does not end in a newline.
     */
    private long writeLines(FileChannel channel, byte[] bytes, long count) throws IOException {
        long size = catchUp(channel);
        if (size != knownBytes) {
            throw new LogFormatException(
                    "line " + (knownLines + 1) + ": cut off (no newline at the end); refusing to append");
        }
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        long at = knownBytes;
        while (buffer.hasRemaining()) {
            at += channel.write(buffer, at);
        }
        channel.force(true);
        forces++;
        long first = knownLines + 1;
        knownBytes = at;
        knownLines += count;
        return first;
    }

    @Override
    public synchronized List<LoggedEvent> readFrom(long position) {
        long from = Math.max(position, 1);
        List<LoggedEvent> events = new ArrayList<>();
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ);
                FileLock lock = channel.lock(0, Long.MAX_VALUE, true)) {
            long size = channel.size();
            refuseShrink(size);
            ByteBuffer buffer = ByteBuffer.allocate(CHUNK);
            ByteArrayOutputStream current = new ByteArrayOutputStream();
            long at = 0;
            long lineNumber = 1;
            long endOfLastLine = 0;
            while (at < size) {
                buffer.clear();
                int n = channel.read(buffer, at);
                if (n < 0) {
                    break;
                }
                byte[] chunk = buffer.array();
                int start = 0;
                for (int i = 0; i < n; i++) {
                    if (chunk[i] == '\n') {
                        if (lineNumber >= from) {
                            current.write(chunk, start, i - start);
                            events.add(new LoggedEvent(lineNumber, parse(lineNumber, decode(current))));
                            current.reset();
                        }
                        start = i + 1;
                        lineNumber++;
                        endOfLastLine = at + i + 1;
                    }
                }
                if (lineNumber >= from) {
                    current.write(chunk, start, n - start);
                }
                at += n;
            }
            if (at > endOfLastLine && lineNumber >= from) {
                events.add(new LoggedEvent(lineNumber, parse(lineNumber, decode(current))));
            }
            knownBytes = endOfLastLine;
            knownLines = lineNumber - 1;
            return events;
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read event log " + file, e);
        }
    }

    @Override
    public synchronized long lastPosition() {
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ);
                FileLock lock = channel.lock(0, Long.MAX_VALUE, true)) {
            long size = catchUp(channel);
            // a cut-off last line still counts
            return size > knownBytes ? knownLines + 1 : knownLines;
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read event log " + file, e);
        }
    }

    /**
     * Counts the lines in {@code [knownBytes, size)} and moves {@code knownBytes} and
     * {@code knownLines} to the last newline found. The caller holds a lock on the file. Returns the
     * file's size, which is larger than {@code knownBytes} exactly when the last line is cut off.
     */
    private long catchUp(FileChannel channel) throws IOException {
        long size = channel.size();
        refuseShrink(size);
        ByteBuffer buffer = ByteBuffer.allocate(CHUNK);
        long at = knownBytes;
        while (at < size) {
            buffer.clear();
            int n = channel.read(buffer, at);
            if (n < 0) {
                break;
            }
            bytesReadForCounting += n;
            LineScan scan = scanLines(buffer.array(), n, at);
            if (scan.lines() > 0) {
                knownLines += scan.lines();
                knownBytes = scan.endOfLastLine();
            }
            at += n;
        }
        return size;
    }

    private void refuseShrink(long size) {
        if (size < knownBytes) {
            throw new LogFormatException("the log file shrank: was " + knownBytes + " bytes, now " + size);
        }
    }

    /**
     * The newlines in {@code chunk[0, length)}, which starts at file offset {@code base}: how many,
     * and the offset just after the last one, or -1 when there is none.
     */
    static LineScan scanLines(byte[] chunk, int length, long base) {
        long lines = 0;
        long endOfLastLine = -1;
        for (int i = 0; i < length; i++) {
            if (chunk[i] == '\n') {
                lines++;
                endOfLastLine = base + i + 1;
            }
        }
        return new LineScan(lines, endOfLastLine);
    }

    /** The result of {@link #scanLines}. */
    record LineScan(long lines, long endOfLastLine) {}

    /**
     * Test seam: the bytes this instance has read to count lines past what it already knew. It
     * stays the same across appends that find the file as this instance left it.
     */
    synchronized long bytesReadForCounting() {
        return bytesReadForCounting;
    }

    /** Test seam: the times this instance has forced the file to disk, once per append or group. */
    synchronized long forces() {
        return forces;
    }

    private static String decode(ByteArrayOutputStream line) {
        return line.toString(StandardCharsets.UTF_8);
    }

    private static Event parse(long lineNumber, String line) {
        try {
            JsonNode node = MAPPER.readTree(line);
            if (node == null || !node.isObject()) {
                throw new IllegalArgumentException("not a JSON object");
            }
            JsonNode v = node.get("v");
            if (v == null || !v.isIntegralNumber()) {
                throw new IllegalArgumentException("missing version \"v\"");
            }
            if (!v.canConvertToInt() || v.intValue() != VERSION) {
                throw new LogVersionException("line " + lineNumber + ": unknown version " + v.asText()
                        + ": this log was written in another format; delete it (Disposable log)");
            }
            JsonNode event = node.get("event");
            if (event == null || !event.isObject()) {
                throw new IllegalArgumentException("missing event object");
            }
            return EventJson.read(event);
        } catch (LogVersionException e) {
            throw e;
        } catch (JsonProcessingException e) {
            throw new LogFormatException("line " + lineNumber + ": not valid JSON: " + e.getOriginalMessage(), e);
        } catch (RuntimeException e) {
            throw new LogFormatException("line " + lineNumber + ": " + e.getMessage(), e);
        }
    }
}
