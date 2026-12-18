package khora.event;

import java.math.BigDecimal;
import java.time.Instant;

/** A value of an attribute: text, a number, an instant, or a reference to a thing. */
public sealed interface Value permits Value.Text, Value.Number, Value.InstantValue, Value.Ref {

    record Text(String v) implements Value {}

    record Number(BigDecimal v) implements Value {}

    record InstantValue(Instant v) implements Value {}

    record Ref(Identity target) implements Value {}
}
