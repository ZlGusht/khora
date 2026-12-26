package khora.event;

import java.util.List;

/** What an event does: assert tuples, read with a query, or answer a read. */
public sealed interface Action permits Action.Assert, Action.Read, Action.Answer {

    record Assert(List<Tuple> tuples) implements Action {}

    record Read(Query query) implements Action {}

    /**
     * The answer to a read: the log position the answer was computed at, the ids of the things it
     * matched, in match order, and the ids of the statements it returned, those of the things their
     * refs point to included. It holds no values: a reader takes them from the statements, see
     * {@link Result#of}.
     */
    record Answer(long position, List<String> things, List<String> statements) implements Action {
        public Answer {
            things = List.copyOf(things);
            statements = List.copyOf(statements);
        }
    }
}
