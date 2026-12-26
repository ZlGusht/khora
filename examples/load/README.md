# Load test

A generator and a bench that put a mix of records into a file log and measure what it costs. It is an
example module (`:examples:load`); nothing in `src/` knows about it.

## What it measures

Four domains beside the upper sample: Nutrition (the existing example), Fitness, Sleep and Workshop. Fitness
and Sleep both have a class `Session`, on purpose. Records are written through the checked SDK
(`Khora.forSystem`, one system per domain); the mix is 50% Sleep, 20% Nutrition, 20% Fitness, 10% Workshop, in
a fixed order, with seed 42.

Per size (default 10 000, 100 000 and 1 000 000 records, each on a fresh log):

- write time and records per second, writing in groups (see "Groups" below), with a write limit per size (default 15 minutes); a size that hits it
  stops, says so in the table, and the rest is measured on what was written. Every table and finding then
  labels that size "N (stopped: M written)", with M the records really written;
- start: opening the log and replaying it into a fresh graph, in process (once);
- CLI start: the wall time of one `khora query --type Meal --scope Nutrition`, timed by `run.sh`;
- six queries (one day of meals, one day of nights, all exercises, all cabinets, every meal, all workouts with
  `after_meal` expanded), each the median of 5 runs, with the bytes of the Answer line in the log and of the
  same Result as JSON;
- log size, events, statements and the heap used after a GC.

Right after writing, and before any query, `Bench` copies each size's log to `build/work/<size>/written.jsonl`
(the queries append a Read and an Answer to `events.jsonl` and grow it, so that file is not the log the Sizes
table describes). `run.sh` times the installed CLI on `written.jsonl`, the log exactly as written, and appends the CLI column and the CLI findings (including what `khora query --type Session` prints) to
`results.md`.

## Groups

`--batch N` (default 1000; `BATCH=n bash run.sh` sets it) writes N records per group through
`Khora.assertAll`, one call per domain per group, instead of one assert per record. `--batch 1` is the old
one-assert-per-record write. For the 10000 size the bench also writes 10000 records with batch 1 on a separate
log (`<work>/10000-single/events.jsonl`) and the Write rates table shows both rates.

Two things differ from batch 1:

- A group is split by domain (each domain's records in their order) and the domains are written in the order
  Sleep, Nutrition, Fitness, Workshop. Inside a group the log order is therefore not the record order; the
  `occurred` instant still is (one minute per record), so compare records by it.
- A draft cannot refer to a thing created by another draft of the same group, so `after_meal` points to the
  latest meal of an earlier group, and a workout of the first group gets none. Every second workout still tries
  to get one.

## Run

    bash examples/load/run.sh                   # the full sizes, about an hour or more
    bash examples/load/run.sh 1000,2000 1      # sizes, then the write limit in minutes: a quick check

It works from any directory, builds the CLI and the bench itself and runs the bench with the heap
`BENCH_XMX` gives, `16g` by default (for example `BENCH_XMX=12g bash examples/load/run.sh`). The 1000000 size at
batch 1000 needs well over 8 GB: the graph alone is about 8 GB, and the replay peaks higher. The CLI runs with its
default heap; when it fails at a size, the CLI start table records its exit code and the first stderr line. That
is a finding about the CLI, not a failure of the bench.
The result is `examples/load/build/results.md`. Results are not committed; copy them where they are kept.
