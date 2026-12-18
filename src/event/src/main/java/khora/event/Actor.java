package khora.event;

import java.util.Optional;

/** Who emitted an event, and on whose behalf when it acted for someone else. */
public record Actor(String id, Optional<String> onBehalfOf) {}
