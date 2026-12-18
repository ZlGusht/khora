package khora.event;

import java.security.SecureRandom;
import java.util.UUID;

/** An event id: an RFC 9562 UUIDv7, so ids sort by the time they were made. */
public record EventId(UUID value) {

    private static final SecureRandom RANDOM = new SecureRandom();

    /** The last 48-bit millisecond timestamp and 12-bit counter handed out, as one 60-bit number. */
    private static long last = -1;

    /**
     * Makes a new id. Within one JVM each id sorts after the previous one: when the clock has not
     * moved on, the 12-bit counter after the timestamp goes up by one (and carries into the timestamp).
     */
    public static EventId next() {
        long timeAndCounter;
        synchronized (EventId.class) {
            timeAndCounter = Math.max(System.currentTimeMillis() << 12, last + 1);
            last = timeAndCounter;
        }
        long msb = (timeAndCounter >>> 12) << 16 | 0x7000L | (timeAndCounter & 0xFFFL);
        long lsb = RANDOM.nextLong() & 0x3FFF_FFFF_FFFF_FFFFL | 0x8000_0000_0000_0000L;
        return new EventId(new UUID(msb, lsb));
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
