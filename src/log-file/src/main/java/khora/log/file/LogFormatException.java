package khora.log.file;

/** The log file holds a line that is not a valid log entry. The message names the line number. */
public final class LogFormatException extends RuntimeException {

    public LogFormatException(String message) {
        super(message);
    }

    public LogFormatException(String message, Throwable cause) {
        super(message, cause);
    }
}
