package khora.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import khora.event.Action;
import khora.event.Actor;
import khora.event.Emitted;
import khora.event.Event;
import khora.event.EventId;
import khora.event.Query;
import khora.event.Result;
import org.junit.jupiter.api.Test;

class EngineTest {

    private static final Instant T = Instant.parse("2026-12-18T10:00:00Z");

    private final ListLog log = new ListLog();
    private final Engine engine = new Engine(log, Clock.fixed(T, ZoneOffset.UTC));

    @Test
    void stampsRecordedFromClock() {
        Event sent = read(Optional.of(Instant.parse("2026-12-17T08:00:00Z")));

        LoggedEvent logged = engine.emit(new Recorder(), sent);

        assertEquals(Optional.of(T), logged.event().recorded());
        assertEquals(sent.id(), logged.event().id());
        assertEquals(sent.body().by(), logged.event().body().by());
        assertEquals(sent.occurred(), logged.event().occurred());
        assertEquals(logged, log.readFrom(1).getFirst());
    }

    @Test
    void logsBeforeDelivering() {
        List<Long> seenLast = new ArrayList<>();
        engine.register((e, d) -> seenLast.add(log.lastPosition()), 1);

        engine.emit(new Recorder(), read(Optional.empty()));
        LoggedEvent second = engine.emit(new Recorder(), read(Optional.empty()));

        assertEquals(List.of(1L, 2L), seenLast);
        assertEquals(2, second.position());
    }

    @Test
    void deliversToEveryOtherSurfaceNotTheEmitter() {
        Recorder a = new Recorder();
        Recorder b = new Recorder();
        Recorder c = new Recorder();
        engine.register(a, 1);
        engine.register(b, 1);
        engine.register(c, 1);

        LoggedEvent sent = engine.emit(a, read(Optional.empty()));

        assertEquals(List.of(), a.got);
        assertEquals(List.of(new Got(sent, Delivery.LIVE)), b.got);
        assertEquals(List.of(new Got(sent, Delivery.LIVE)), c.got);
    }

    @Test
    void registerCatchesUpFromPosition() {
        Recorder other = new Recorder();
        engine.emit(other, read(Optional.empty()));
        LoggedEvent second = engine.emit(other, read(Optional.empty()));
        LoggedEvent third = engine.emit(other, read(Optional.empty()));
        Recorder s = new Recorder();

        engine.register(s, 2);
        LoggedEvent fourth = engine.emit(other, read(Optional.empty()));

        assertEquals(
                List.of(
                        new Got(second, Delivery.CATCH_UP),
                        new Got(third, Delivery.CATCH_UP),
                        new Got(fourth, Delivery.LIVE)),
                s.got);
        assertEquals(4, engine.lastPosition());
    }

    @Test
    void emitFromInsideReceiveIsLoggedAfter() {
        Recorder a = new Recorder();
        Surface b = new Surface() {
            @Override
            public void receive(LoggedEvent e, Delivery d) {
                if (e.event().body().action() instanceof Action.Read) {
                    engine.emit(this, answer(e.event().id()));
                }
            }
        };
        engine.register(a, 1);
        engine.register(b, 1);

        engine.emit(a, read(Optional.empty()));

        List<LoggedEvent> all = log.readFrom(1);
        assertEquals(2, all.size());
        assertEquals(1, all.get(0).position());
        assertInstanceOf(Action.Read.class, all.get(0).event().body().action());
        assertEquals(2, all.get(1).position());
        assertInstanceOf(Action.Answer.class, all.get(1).event().body().action());
        assertEquals(List.of(new Got(all.get(1), Delivery.LIVE)), a.got);
    }

    @Test
    void surfaceRegisteredDuringDeliveryGetsEachEventOnce() {
        Recorder late = new Recorder();
        Recorder early = new Recorder();
        engine.register((e, d) -> engine.register(late, e.position()), 1);
        engine.register(early, 1);

        LoggedEvent sent = engine.emit(new Recorder(), read(Optional.empty()));

        assertEquals(List.of(new Got(sent, Delivery.LIVE)), early.got);
        assertEquals(List.of(new Got(sent, Delivery.CATCH_UP)), late.got);
        assertEquals(1, engine.lastPosition());
    }

    @Test
    void nestedEmitReachesLaterSurfacesInLogOrder() {
        Recorder a = new Recorder();
        Recorder c = new Recorder();
        engine.register(a, 1);
        engine.register(new Answerer(), 1);
        engine.register(c, 1);

        engine.emit(a, read(Optional.empty()));

        List<LoggedEvent> all = log.readFrom(1);
        assertEquals(List.of(new Got(all.get(0), Delivery.LIVE), new Got(all.get(1), Delivery.LIVE)), c.got);
    }

    @Test
    void eventsEmittedDuringCatchUpReachTheNewSurface() {
        Recorder other = new Recorder();
        engine.register(new Answerer(), 1);
        engine.emit(other, answer(EventId.next()));
        List<Got> got = new ArrayList<>();
        Surface s = new Surface() {
            @Override
            public void receive(LoggedEvent e, Delivery d) {
                got.add(new Got(e, d));
                if (d == Delivery.CATCH_UP) {
                    engine.emit(this, read(Optional.empty()));
                }
            }
        };

        engine.register(s, 1);

        List<LoggedEvent> all = log.readFrom(1);
        assertEquals(3, all.size());
        assertInstanceOf(Action.Read.class, all.get(1).event().body().action());
        assertInstanceOf(Action.Answer.class, all.get(2).event().body().action());
        assertEquals(List.of(new Got(all.get(0), Delivery.CATCH_UP), new Got(all.get(2), Delivery.LIVE)), got);
    }

    @Test
    void emitAllAppendsThenDeliversInOrder() {
        Recorder emitter = new Recorder();
        Recorder other = new Recorder();
        List<Long> seenLast = new ArrayList<>();
        engine.register(emitter, 1);
        engine.register((e, d) -> seenLast.add(log.lastPosition()), 1);
        engine.register(other, 1);
        Event first = read(Optional.of(Instant.parse("2026-12-17T08:00:00Z")));
        Event second = read(Optional.empty());
        Event third = read(Optional.empty());

        List<LoggedEvent> logged = engine.emitAll(emitter, List.of(first, second, third));

        assertEquals(List.of(1L, 2L, 3L), logged.stream().map(LoggedEvent::position).toList());
        assertEquals(List.of(first.id(), second.id(), third.id()),
                logged.stream().map(l -> l.event().id()).toList());
        assertEquals(List.of(Optional.of(T), Optional.of(T), Optional.of(T)),
                logged.stream().map(l -> l.event().recorded()).toList());
        assertEquals(first.occurred(), logged.getFirst().event().occurred());
        assertEquals(logged, log.readFrom(1));
        assertEquals(List.of(3L, 3L, 3L), seenLast);
        assertEquals(List.of(), emitter.got);
        assertEquals(List.of(
                new Got(logged.get(0), Delivery.LIVE),
                new Got(logged.get(1), Delivery.LIVE),
                new Got(logged.get(2), Delivery.LIVE)), other.got);
    }

    @Test
    void emitAllFromInsideReceiveIsDeliveredAfterTheCurrentEvent() {
        Recorder a = new Recorder();
        Recorder c = new Recorder();
        engine.register(a, 1);
        engine.register((e, d) -> {
            if (d == Delivery.LIVE && e.event().body().action() instanceof Action.Read) {
                engine.emitAll(new Recorder(), List.of(answer(e.event().id()), answer(e.event().id())));
            }
        }, 1);
        engine.register(c, 1);

        engine.emit(a, read(Optional.empty()));

        List<LoggedEvent> all = log.readFrom(1);
        assertEquals(3, all.size());
        assertEquals(List.of(
                new Got(all.get(0), Delivery.LIVE),
                new Got(all.get(1), Delivery.LIVE),
                new Got(all.get(2), Delivery.LIVE)), c.got);
    }

    @Test
    void emitAllEmptyDoesNothing() {
        Recorder other = new Recorder();
        engine.register(other, 1);

        List<LoggedEvent> logged = engine.emitAll(new Recorder(), List.of());

        assertEquals(List.of(), logged);
        assertEquals(0, log.lastPosition());
        assertEquals(0, log.appendAllCalls);
        assertEquals(List.of(), other.got);
    }

    @Test
    void defaultAppendAllOfNothingReturnsTheNextPosition() {
        log.append(read(Optional.empty()));

        assertEquals(2, log.appendAll(List.of()));
        assertEquals(1, log.lastPosition());
    }

    private static Event read(Optional<Instant> occurred) {
        return new Event(
                EventId.next(),
                Optional.empty(),
                Optional.empty(),
                occurred,
                new Emitted(
                        new Actor("tester", Optional.empty()),
                        new Action.Read(new Query.ByType("thing", Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty()))));
    }

    private static Event answer(EventId to) {
        return new Event(
                EventId.next(),
                Optional.of(to),
                Optional.empty(),
                Optional.empty(),
                new Emitted(new Actor("answerer", Optional.empty()), new Action.Answer(0, List.of(), List.of())));
    }

    private record Got(LoggedEvent event, Delivery delivery) {}

    /** Answers every read it receives live. */
    private final class Answerer implements Surface {
        @Override
        public void receive(LoggedEvent e, Delivery d) {
            if (d == Delivery.LIVE && e.event().body().action() instanceof Action.Read) {
                engine.emit(this, answer(e.event().id()));
            }
        }
    }

    private static final class Recorder implements Surface {
        final List<Got> got = new ArrayList<>();

        @Override
        public void receive(LoggedEvent e, Delivery d) {
            got.add(new Got(e, d));
        }
    }

    /** An in-memory log: positions start at 1. */
    private static final class ListLog implements EventLog {
        private final List<Event> events = new ArrayList<>();
        int appendAllCalls;

        @Override
        public long appendAll(List<Event> group) {
            appendAllCalls++;
            return EventLog.super.appendAll(group);
        }

        @Override
        public long append(Event e) {
            events.add(e);
            return events.size();
        }

        @Override
        public List<LoggedEvent> readFrom(long position) {
            List<LoggedEvent> out = new ArrayList<>();
            for (long p = Math.max(position, 1); p <= events.size(); p++) {
                out.add(new LoggedEvent(p, events.get((int) (p - 1))));
            }
            return out;
        }

        @Override
        public long lastPosition() {
            return events.size();
        }
    }
}
