# Load test

A generator and a bench that put a mix of records into a file log and measure what it costs. It is an
example module (`:examples:load`); nothing in `src/` knows about it.

## What it measures

Five domains beside the upper sample: Nutrition (the existing example), Fitness, Sleep, Workshop and Mountains.
Fitness and Sleep both have a class `Session`, on purpose. Records are written through the checked SDK
(`Khora.forSystem`, one system per domain); in a fixed order, with seed 42, the mix is the 12-record cycle
`S N S F M S N S F S W M`: 5 Sleep, 2 Nutrition, 2 Fitness, 2 Mountains and 1 Workshop in every 12.

Mountains is a catalog (5 mountains, 6 platforms, 10 bikes, 8 vehicles, 6 backpacks, 12 items, 40 routes) plus one
Outing per record on a random catalog route. Every second outing is tracked: a Track and `--track-points N`
TrackPoints (default 20) go in its draft, and every tenth tracked outing also creates an own Route
(`from_track`) in the same draft. `after_night` falls on the same outings as the tracking from the second group on; in the first group
no outing gets one (see "Groups"), though every second one is tracked.

The generator keeps these rules; the system does not enforce them (the ontology has no such constraints):

- the packed volume of a backpack is at most its `capacity_l` (when no item fits, the outing gets no `packed`);
- a downhill route gets a bike with `travel_mm` of at least 160;
- a route with access `4x4 only` gets a vehicle with `four_by_four` yes and `ground_clearance_mm` of at least 200;
- an outing with a bike gets a vehicle with `bike_slots` of at least 1.

Per size (default 10 000, 100 000 and 1 000 000 records, each on a fresh log):

- write time and records per second, writing in groups (see "Groups" below), with a write limit per size (default 15 minutes); a size that hits it
  stops, says so in the table, and the rest is measured on what was written. Every table and finding then
  labels that size "N (stopped: M written)", with M the records really written;
- start: opening the log and replaying it into a fresh graph, in process (once);
- CLI start: the wall time of one `khora query --type Meal --scope Nutrition`, timed by `run.sh`;
- thirteen queries: one day of meals, one day of nights, all exercises, all cabinets, every meal, all workouts
  with `after_meal` expanded, and for Mountains all routes, all MTB routes (downhill included), all
  full-suspension bikes (downhill included), all vehicles, one day of outings, all backpacks and all outings with
  `after_night` expanded; each the median of 5 runs, with the bytes of the Answer line in the log and of the
  same Result as JSON;
- log size, events, statements and the heap used after a GC.

Right after writing, and before any query, `Bench` copies each size's log to `build/work/<size>/written.jsonl`
(the queries append a Read and an Answer to `events.jsonl` and grow it, so that file is not the log the Sizes
table describes). `run.sh` times the installed CLI on `written.jsonl`, the log exactly as written, and appends the CLI column and the CLI findings (including what `khora query --type Session` prints) to
`results.md`.

Two questions are not asked, because `Query` has only `ByType` (class, scope, a time range) and `RelatedTo`:

- "backpacks over 30 L": there is no number filter, so the bench asks for all backpacks;
- "routes imported from Komoot": `RelatedTo(thing, attribute)` follows the attribute from the given thing
  forward (the things its `attribute` values point to; the Javadoc of `Query.RelatedTo` says the reverse), so `RelatedTo(komoot, source)` answers nothing; there is
  no way to ask for the things that point to Komoot, and the row is left out.

## Memory of the tracks

A tracked outing adds about 2 + 6 x N statements: the Track's type and the outing's `tracked_by`, and per
TrackPoint six (`type`, `in_track`, `lat`, `lon`, `ele_m`, `at`). At N = 20 that is about 122
statements. One outing in two is tracked and one record in six is an outing, so one tracked outing falls in each
12-record cycle. Raise or lower N with `--track-points N` or `TRACK_POINTS=n bash run.sh`. Size the heap
(`BENCH_XMX`) from the statements column of the Sizes table.

Measured at N = 20 (heap after GC, linear in the number of records): about 32.5 statements, 11.5 KB of graph and
20.7 KB of replay peak per record. The replay is the peak because `FileEventLog.readFrom` returns the whole parsed log
as a list beside the growing graph. At N = 5 it is about 23.7 statements, 8.8 KB of graph and 15.6 KB of peak.

| records | N | graph | replay peak | fits `-Xmx16g` |
|---|---|---|---|---|
| 100 000 | 20 | about 1.2 GB | about 2.1 GB | yes |
| 1 000 000 | 20 | about 11.5 GB | about 20.7 GB | no (out of memory while replaying) |
| 1 000 000 | 5 | about 8.8 GB | about 15.6 GB | at the edge |

So the default sizes stop at 500 000. To run 1 000 000 use `TRACK_POINTS=0` (no tracks) or a bigger machine. The
largest size that fits 16g at N = 20 is about 600 000 records. The CLI runs with its default heap and replays the
same way, so expect it to fail above roughly 290 000 records at N = 20.

## Groups

`--batch N` (default 1000; `BATCH=n bash run.sh` sets it) writes N records per group through
`Khora.assertAll`, one call per domain per group, instead of one assert per record. `--batch 1` is the old
one-assert-per-record write. For the 10000 size the bench also writes 10000 records with batch 1 on a separate
log (`<work>/10000-single/events.jsonl`) and the Write rates table shows both rates.

Two things differ from batch 1:

- A group is split by domain (each domain's records in their order) and the domains are written in the order
  Sleep, Nutrition, Fitness, Mountains, Workshop. Inside a group the log order is therefore not the record order; the
  `occurred` instant still is (one minute per record), so compare records by it.
- A draft cannot refer to a thing created by another draft of the same group, so `after_meal` points to the
  latest meal of an earlier group, and a workout of the first group gets none. Every second workout still tries
  to get one. The same holds for `after_night` on outings: with `--batch 1000`, size 1000 is one group, so it
  shows 0 outings with `after_night` while every second outing is tracked.

## Run

    bash examples/load/run.sh                   # sizes 10000,100000,500000, about an hour or more
    bash examples/load/run.sh 1000,2000 1      # sizes, then the write limit in minutes: a quick check

It works from any directory, builds the CLI and the bench itself and runs the bench with the heap
`BENCH_XMX` gives, `16g` by default (for example `BENCH_XMX=12g bash examples/load/run.sh`). The 1 000 000 size at 20
track points needs about 21 GB at replay (see "Memory of the tracks"), so it is not in the default sizes. The CLI runs with its
default heap; when it fails at a size, the CLI start table records its exit code and the first stderr line. That
is a finding about the CLI, not a failure of the bench.
The result is `examples/load/build/results.md`. Results are not committed; copy them where they are kept.
