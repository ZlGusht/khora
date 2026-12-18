package khora.event;

/** What an actor emitted: the actor and its action. */
public record Emitted(Actor by, Action action) {}
