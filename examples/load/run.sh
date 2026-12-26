#!/usr/bin/env bash
# The load test: builds the khora CLI and the bench, runs the bench, times the CLI on each size's log.
#   bash examples/load/run.sh                    sizes 10000,100000,500000, 15 minutes write limit per size
#   bash examples/load/run.sh 1000,2000 1        sizes and the limit in minutes, e.g. for a quick check
# BATCH=n sets the records per group (default 1000).
# TRACK_POINTS=n sets the TrackPoints of a tracked outing (default 20).
# BENCH_XMX sets the bench's heap (default 16g): 1000000 at 20 track points needs about 21 GB at replay (TRACK_POINTS=0 or a bigger machine). The CLI keeps its default heap.
# Results: examples/load/build/results.md (not committed). Works from any directory.
set -u
cd "$(dirname "$0")/../.."

SIZES=${1:-10000,100000,500000}
LIMIT=${2:-15}
KHORA="$PWD/src/cli/build/install/khora/bin/khora"
BENCH="$PWD/examples/load/build/install/load-bench/bin/load-bench"
WORK="$PWD/examples/load/build/work"
RESULTS="$PWD/examples/load/build/results.md"

./gradlew -q :cli:installDist :examples:load:installDist || exit 1

rm -rf "$WORK"
JAVA_OPTS="-Xmx${BENCH_XMX:-16g}" "$BENCH" --sizes "$SIZES" --limit-minutes "$LIMIT" --batch "${BATCH:-1000}" --track-points "${TRACK_POINTS:-20}" --single-size 10000 --work "$WORK" --out "$RESULTS" || exit 1

export KHORA_ACTOR=Ic
{
    echo
    echo "## CLI start"
    echo
    echo "Wall time of one \`khora query --type Meal --scope Nutrition\` (a new JVM, the log opened and replayed,"
    echo "the query answered and printed), on a copy of each size's log exactly as written (records only, before any query of the bench"
    echo "appended its Read and Answer events), with the default heap. A size shown as \"N (stopped: M written)\""
    echo "hit the write limit; its log holds M records."
    echo
    echo "| size | wall s | exit | lines printed |"
    echo "|---|---|---|---|"
} >> "$RESULTS"
now() { perl -MTime::HiRes=time -e 'printf "%.3f", time'; }
OUT=$(mktemp)
ERR=$(mktemp)
for size in ${SIZES//,/ }; do
    log="$WORK/$size/written.jsonl"
    label=$(cat "$WORK/$size/label.txt" 2>/dev/null || echo "$size")
    [ -f "$log" ] || { echo "| $label | - | no log | - |" >> "$RESULTS"; continue; }
    start=$(now)
    KHORA_LOG="$log" "$KHORA" query --type Meal --scope Nutrition > "$OUT" 2> "$ERR"
    code=$?
    end=$(now)
    if [ -z "$start" ] || [ -z "$end" ]; then
        echo "run.sh: perl timing failed" >&2
        exit 1
    fi
    lines=$(wc -l < "$OUT" | tr -d ' ')
    note=""
    if [ "$code" -ne 0 ]; then
        note=" (stderr: $(head -n 1 "$ERR"))"
    fi
    echo "| $label | $(perl -e "printf '%.2f', $end - $start") | $code$note | $lines |" >> "$RESULTS"
done
rm -f "$OUT" "$ERR"

first=${SIZES%%,*}
log="$WORK/$first/written.jsonl"
firstlabel=$(cat "$WORK/$first/label.txt" 2>/dev/null || echo "$first")
errfile=$(mktemp)
KHORA_LOG="$log" "$KHORA" query --type Session > /dev/null 2> "$errfile"
code=$?
{
    echo
    echo "## Findings: the CLI"
    echo
    echo "- \`khora query --type Session\` on the log of size $firstlabel: exit $code, stderr:"
    echo
    sed 's/^/      /' "$errfile"
} >> "$RESULTS"
rm -f "$errfile"

echo
cat "$RESULTS"
