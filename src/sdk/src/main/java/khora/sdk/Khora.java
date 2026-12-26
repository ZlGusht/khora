package khora.sdk;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.LongSupplier;
import khora.engine.Delivery;
import khora.engine.Engine;
import khora.engine.LoggedEvent;
import khora.engine.Surface;
import khora.event.Action;
import khora.event.Action.Answer;
import khora.event.Actor;
import khora.event.Emitted;
import khora.event.Event;
import khora.event.EventId;
import khora.event.Query;
import khora.event.Result;
import khora.event.Statements;
import khora.event.Identity;
import khora.event.Identity.Id;
import khora.event.Tuple;
import khora.event.Value.Ref;
import khora.ontology.Checker;
import khora.ontology.Core;
import khora.ontology.OntologyView;

/**
 * What callers use to assert and query through the engine, as one actor. Every assert and every
 * query is a logged event; a query's result is rebuilt from the logged Answer to its logged Read,
 * whose statement ids are read back through {@link Statements} (usually the graph).
 *
 * <p>Khora does not register itself: the caller registers it, usually from
 * {@code engine.lastPosition() + 1}, after the surface that answers reads. It ignores every event
 * except the Answer to the Read it is waiting on.
 */
public final class Khora implements Surface {

    private final Engine engine;
    private final Actor actor;

    /** The id of the Read a running query waits on; null when none is running. */
    private EventId waitingOn;

    /** The Answer to {@link #waitingOn}, once it arrived. */
    private Answer answer;

    /** Reads the statements an Answer lists. */
    private final Statements statements;

    /** The position the answering surface has reached; {@link #query} checks {@code atLeastPosition} against it. */
    private final LongSupplier appliedPosition;

    /** Checks asserts against the ontology; null for the unchecked constructors. */
    private final Checker checker;

    /** The scope given to created things that name none; empty when nothing is added. */
    private final Optional<String> defaultScopeId;

    /** Checks {@code atLeastPosition} against the engine's last position. */
    public Khora(Engine engine, Actor actor, Clock clock, Statements statements) {
        this(engine, actor, clock, statements, engine::lastPosition);
    }

    /**
     * Checks {@code atLeastPosition} against {@code appliedPosition}: the position up to which the
     * surface that answers reads has applied the log (for the graph, {@code GraphSurface::appliedPosition}).
     */
    public Khora(Engine engine, Actor actor, Clock clock, Statements statements, LongSupplier appliedPosition) {
        this.engine = engine;
        this.actor = actor;
        this.statements = statements;
        this.appliedPosition = appliedPosition;
        this.checker = null;
        this.defaultScopeId = Optional.empty();
    }

    /**
     * As the five-argument form, but every assert is first checked against the ontology {@code view}
     * shows, after adding {@code member_of defaultScopeId} to each created thing that has no
     * {@code member_of}. A refused assert emits nothing.
     */
    public Khora(Engine engine, Actor actor, Clock clock, Statements statements, LongSupplier appliedPosition,
            OntologyView view, Optional<String> defaultScopeId) {
        this.engine = engine;
        this.actor = actor;
        this.statements = statements;
        this.appliedPosition = appliedPosition;
        this.checker = new Checker(view);
        this.defaultScopeId = defaultScopeId;
    }

    /**
     * A checked handle that acts as the system {@code systemName}, in scope {@code scopeId}.
     *
     * <p>The actor is {@code Actor("system:" + systemName, empty)}: {@code by} stays a text id for
     * now. The core ontology's Principal is the intended shape; making {@code by} a Principal ref,
     * checked here, is the next step (option B).
     */
    public static Khora forSystem(Engine engine, String systemName, Clock clock, Statements statements,
            LongSupplier appliedPosition, OntologyView view, String scopeId) {
        return new Khora(engine, new Actor("system:" + systemName, Optional.empty()), clock, statements, appliedPosition,
                view, Optional.of(scopeId));
    }

    /**
     * Emits an assert of {@code tuples} by this actor; {@code occurred} is when what it says happened.
     *
     * @throws RefusedException when this handle checks and the tuples break the ontology; nothing is
     *     emitted then
     */
    public Receipt assertTuples(List<Tuple> tuples, Optional<Instant> occurred) {
        if (checker != null) {
            tuples = withDefaultScope(tuples);
            List<khora.ontology.Refusal> refusals = checker.check(tuples);
            if (!refusals.isEmpty()) {
                throw new RefusedException(refusals);
            }
        }
        LoggedEvent logged = engine.emit(this, assertEvent(tuples, occurred));
        return new Receipt(logged.event().id(), logged.position());
    }

    /**
     * Emits one assert per draft, in order, at consecutive positions, with one log write for the
     * group. Each draft becomes its own event, with its own id and {@code occurred}.
     *
     * <p>When this handle checks, every draft is checked first, the default scope included, against
     * the graph as it is before the group. Two limits follow:
     *
     * <ul>
     *   <li>a draft cannot refer to a thing another draft of the group creates: it is refused as an
     *       unknown thing;
     *   <li>a stored id (an {@link Id}) may be the identity of tuples in only one draft of the group:
     *       a statement about a stored thing, or a retraction of a stored statement, in a second draft
     *       is refused, even when the two would be accepted one after the other. Limits counted on
     *       stored things ({@code maxCount}, the {@code member_of} of a retyped thing, a retraction)
     *       are checked per draft, so this guard keeps a group from breaking them. Several tuples
     *       about the same stored id within one draft are checked as in {@link #assertTuples}.
     * </ul>
     *
     * <p>Ids used only as ref values are not limited.
     *
     * @throws RefusedException naming the first refused draft (for a stored id in two drafts, the
     *     later one); nothing of the group is emitted then
     */
    public List<Receipt> assertAll(List<Draft> drafts) {
        List<List<Tuple>> checkedTuples = new ArrayList<>(drafts.size());
        for (int i = 0; i < drafts.size(); i++) {
            List<Tuple> tuples = drafts.get(i).tuples();
            if (checker != null) {
                tuples = withDefaultScope(tuples);
                List<khora.ontology.Refusal> refusals = checker.check(tuples);
                if (!refusals.isEmpty()) {
                    throw new RefusedException(i, refusals);
                }
            }
            checkedTuples.add(tuples);
        }
        if (checker != null) {
            refuseStoredIdsInTwoDrafts(checkedTuples);
        }
        List<Event> events = new ArrayList<>(drafts.size());
        for (int i = 0; i < drafts.size(); i++) {
            events.add(assertEvent(checkedTuples.get(i), drafts.get(i).occurred()));
        }
        return engine.emitAll(this, events).stream()
                .map(logged -> new Receipt(logged.event().id(), logged.position()))
                .toList();
    }

    /** Refuses the group when a stored id is the identity of tuples in more than one draft. */
    private static void refuseStoredIdsInTwoDrafts(List<List<Tuple>> drafts) {
        Map<Id, Integer> firstDraft = new HashMap<>();
        for (int i = 0; i < drafts.size(); i++) {
            int draft = i;
            List<Tuple> tuples = drafts.get(i);
            for (int k = 0; k < tuples.size(); k++) {
                if (tuples.get(k).identity() instanceof Id id) {
                    int j = firstDraft.computeIfAbsent(id, unused -> draft);
                    if (j != draft) {
                        throw new RefusedException(draft, List.of(new khora.ontology.Refusal(k,
                                id.value() + " is also stated by draft " + j + " of this group")));
                    }
                }
            }
        }
    }

    private Event assertEvent(List<Tuple> tuples, Optional<Instant> occurred) {
        return new Event(
                EventId.next(),
                Optional.empty(),
                Optional.empty(),
                occurred,
                new Emitted(actor, new Action.Assert(tuples)));
    }

    private List<Tuple> withDefaultScope(List<Tuple> tuples) {
        if (defaultScopeId.isEmpty()) {
            return tuples;
        }
        List<Tuple> all = new ArrayList<>(tuples);
        for (Tuple t : tuples) {
            if (t.attribute().isEmpty() && !hasMemberOf(tuples, t.identity())) {
                all.add(new Tuple(t.identity(), Optional.of(Core.MEMBER_OF),
                        Optional.of(new Ref(new Id(defaultScopeId.get())))));
            }
        }
        return all;
    }

    private static boolean hasMemberOf(List<Tuple> tuples, Identity thing) {
        return tuples.stream().anyMatch(
                t -> t.identity().equals(thing) && t.attribute().equals(Optional.of(Core.MEMBER_OF)));
    }

    /**
     * Emits a Read of {@code q} and returns the result of its Answer, read back from the Answer's ids.
     *
     * @param atLeastPosition the answering surface must have applied the log up to this position
     *     first (for reading one's own writes)
     * @throws IllegalStateException when the applied position is behind {@code atLeastPosition}, or
     *     when no Answer to the Read arrived while it was emitted, or when it lists a statement
     *     {@link Statements} does not know
     */
    public Result query(Query q, long atLeastPosition) {
        long applied = appliedPosition.getAsLong();
        if (applied < atLeastPosition) {
            throw new IllegalStateException(
                    "the log is applied up to position " + applied + ", query needs at least " + atLeastPosition);
        }
        EventId read = EventId.next();
        waitingOn = read;
        try {
            engine.emit(this, new Event(
                    read, Optional.empty(), Optional.empty(), Optional.empty(), new Emitted(actor, new Action.Read(q))));
            if (answer == null) {
                throw new IllegalStateException("no answer to read " + read);
            }
            return Result.of(answer, statements);
        } finally {
            waitingOn = null;
            answer = null;
        }
    }

    @Override
    public void receive(LoggedEvent e, Delivery d) {
        Event event = e.event();
        if (waitingOn != null
                && event.body().action() instanceof Answer a
                && event.trigger().equals(Optional.of(waitingOn))) {
            answer = a;
        }
    }
}
