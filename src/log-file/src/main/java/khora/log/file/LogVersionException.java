package khora.log.file;

/**
 * The log file holds a line in another format version: the log was written in another format and,
 * until a migration exists, is deleted (Disposable log). The message names the line number.
 */
public final class LogVersionException extends RuntimeException {

    public LogVersionException(String message) {
        super(message);
    }
}
