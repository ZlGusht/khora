package khora.sdk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import khora.event.Identity.Id;
import khora.event.Identity.Temp;
import khora.event.Tuple;
import khora.event.Value.Number;
import khora.event.Value.Ref;
import khora.event.Value.Text;
import org.junit.jupiter.api.Test;

class TuplesTest {

    @Test
    void setOnAStoredThing() {
        List<Tuple> tuples = new Tuples()
                .set(new Id("e/0"), "grams", new Number(new BigDecimal(120)))
                .set(new Id("e/0"), "next", new Ref(new Id("f/0")))
                .build();

        assertEquals(new Tuple(new Id("e/0"), Optional.of("grams"), Optional.of(new Number(new BigDecimal(120)))),
                tuples.getFirst());
        assertEquals(2, tuples.size());
    }

    @Test
    void setOnATempStillNeedsItsCreate() {
        assertThrows(IllegalArgumentException.class,
                () -> new Tuples().set(new Temp("_:x"), "kind", new Text("note")).build());
        List<Tuple> ok = new Tuples().create("_:x").set(new Temp("_:x"), "kind", new Text("note")).build();
        assertEquals(2, ok.size());
    }

    @Test
    void retractNamesAStoredStatement() {
        List<Tuple> tuples = new Tuples().retract("e/2").build();

        assertEquals(List.of(new Tuple(new Id("e/2"), Optional.of("retracted"), Optional.of(new Text("true")))), tuples);
    }

    @Test
    void retractedOnATempIsRefused() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new Tuples().create("_:n").set("_:n", "retracted", new Text("true")).build());
        assertTrue(e.getMessage().contains("retracted"), e.getMessage());
    }

    @Test
    void tempCreatedTwiceIsRefused() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new Tuples().create("_:x").create("_:x").build());
        assertTrue(e.getMessage().contains("created twice"), e.getMessage());
        assertTrue(e.getMessage().contains("_:x"), e.getMessage());
    }

    @Test
    void tempNameWithoutPrefixIsRefused() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new Tuples().create("meal").build());
        assertTrue(e.getMessage().contains("_:"), e.getMessage());
        assertTrue(e.getMessage().contains("meal"), e.getMessage());
    }

    @Test
    void refToACreatedTempBuilds() {
        List<Tuple> tuples = new Tuples()
                .create("_:meal")
                .create("_:oats")
                .set("_:meal", "contains", new Ref(new Temp("_:oats")))
                .build();

        assertEquals(3, tuples.size());
        assertEquals(new Tuple(new Temp("_:meal"), Optional.of("contains"), Optional.of(new Ref(new Temp("_:oats")))),
                tuples.get(2));
    }
}
