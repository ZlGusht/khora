package khora.engine;

/** How a surface got an event: as it was emitted, or replayed from the log on registering. */
public enum Delivery {
    LIVE,
    CATCH_UP
}
