package khora.event;

/** Names a thing: a temporary name inside one assert, or a stored id. */
public sealed interface Identity permits Identity.Temp, Identity.Id {

    /** A name local to one assert; starts with {@code _:}. */
    record Temp(String name) implements Identity {}

    /** A stored id, {@code <event id>/<n>}. */
    record Id(String value) implements Identity {}
}
