package khora.log.file;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.cfg.JsonNodeFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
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
 * An event log kept in one file: one JSON line per event, {@code {"v":1,"event":{…}}}, where the
 * event is the object {@link EventJson} writes. A position is the line number, from 1; it is not
 * stored in the line.
 *
 * <p>Several processes may use the same file. Appends hold an exclusive lock on the file, count
 * its lines, write one line and force it to disk. Reads hold a shared lock, so they never see half
 * of a line being written.
 */
public final class FileEventLog implements EventLog {

    /** The version every line carries. */
    static final int VERSION = 1;

    /** Same number handling as {@link EventJson}, so numbers keep their exact digits. */
    private static final ObjectMapper MAPPER = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .disable(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
            .build();

    private final Path file;

    /** Opens the log at {@code file}, creating its parent folders and the file when missing. */
    public FileEventLog(Path file) {
        this.file = file;
        try {
            Path parent = file.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            try (FileChannel ignored = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
                // created if missing; nothing to write
            }
        } catch (IOException e) {
            throw new UncheckedIOException("cannot open event log " + file, e);
        }
    }

    @Override
    public long append(Event e) {
        byte[] line = ("{\"v\":" + VERSION + ",\"event\":" + EventJson.write(e) + "}\n")
                .getBytes(StandardCharsets.UTF_8);
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ, StandardOpenOption.WRITE);
                FileLock lock = channel.lock()) {
            byte[] content = readAll(channel);
            if (content.length > 0 && content[content.length - 1] != '\n') {
                throw new LogFormatException(
                        "line " + countLines(content) + ": cut off (no newline at the end); refusing to append");
            }
            long position = countLines(content) + 1;
            ByteBuffer buffer = ByteBuffer.wrap(line);
            long at = content.length;
            while (buffer.hasRemaining()) {
                at += channel.write(buffer, at);
            }
            channel.force(true);
            return position;
        } catch (IOException ex) {
            throw new UncheckedIOException("cannot append to event log " + file, ex);
        }
    }

    @Override
    public List<LoggedEvent> readFrom(long position) {
        List<String> lines = lines(read());
        List<LoggedEvent> events = new ArrayList<>();
        for (long n = Math.max(position, 1); n <= lines.size(); n++) {
            events.add(new LoggedEvent(n, parse(n, lines.get((int) (n - 1)))));
        }
        return events;
    }

    @Override
    public long lastPosition() {
        return countLines(read());
    }

    private byte[] read() {
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ);
                FileLock lock = channel.lock(0, Long.MAX_VALUE, true)) {
            return readAll(channel);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot read event log " + file, e);
        }
    }

    private static byte[] readAll(FileChannel channel) throws IOException {
        long size = channel.size();
        if (size > Integer.MAX_VALUE) {
            throw new IOException("event log larger than 2 GiB");
        }
        ByteBuffer buffer = ByteBuffer.allocate((int) size);
        while (buffer.hasRemaining()) {
            if (channel.read(buffer, buffer.position()) < 0) {
                break;
            }
        }
        return buffer.array();
    }

    /** Lines end with a newline; a last line without one (cut off) still counts. */
    private static long countLines(byte[] content) {
        long lines = 0;
        for (byte b : content) {
            if (b == '\n') {
                lines++;
            }
        }
        if (content.length > 0 && content[content.length - 1] != '\n') {
            lines++;
        }
        return lines;
    }

    private static List<String> lines(byte[] content) {
        String text = new String(content, StandardCharsets.UTF_8);
        List<String> lines = new ArrayList<>();
        int start = 0;
        while (start < text.length()) {
            int end = text.indexOf('\n', start);
            if (end < 0) {
                lines.add(text.substring(start));
                break;
            }
            lines.add(text.substring(start, end));
            start = end + 1;
        }
        return lines;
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
                throw new IllegalArgumentException("unknown version " + v.asText());
            }
            JsonNode event = node.get("event");
            if (event == null || !event.isObject()) {
                throw new IllegalArgumentException("missing event object");
            }
            return EventJson.read(MAPPER.writeValueAsString(event));
        } catch (JsonProcessingException e) {
            throw new LogFormatException("line " + lineNumber + ": not valid JSON: " + e.getOriginalMessage(), e);
        } catch (RuntimeException e) {
            throw new LogFormatException("line " + lineNumber + ": " + e.getMessage(), e);
        }
    }
}
