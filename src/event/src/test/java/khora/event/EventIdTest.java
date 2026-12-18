package khora.event;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class EventIdTest {

    @Test
    void isVersion7() {
        assertEquals(7, EventId.next().value().version());
    }

    @Test
    void laterIdsSortAfter() {
        String previous = EventId.next().toString();
        for (int i = 0; i < 1000; i++) {
            String current = EventId.next().toString();
            assertTrue(current.compareTo(previous) > 0, previous + " should sort before " + current);
            previous = current;
        }
    }
}
