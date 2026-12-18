package khora.event;

import java.util.List;

/** What an event does: assert tuples, read with a query, or answer a read. */
public sealed interface Action permits Action.Assert, Action.Read, Action.Answer {

    record Assert(List<Tuple> tuples) implements Action {}

    record Read(Query query) implements Action {}

    record Answer(Result result) implements Action {}
}
