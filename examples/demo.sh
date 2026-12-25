#!/usr/bin/env bash
# The ontology demo, step by step, on a fresh temporary log.
# Run from the repository root after ./gradlew :cli:installDist:
#   bash examples/demo.sh
# It builds the Nutrition example's record-meal app itself.
set -u
cd "$(dirname "$0")/.."

KHORA=src/cli/build/install/khora/bin/khora
RECORD=examples/nutrition/build/install/record-meal/bin/record-meal
if [ ! -x "$KHORA" ]; then
    echo "no $KHORA: run ./gradlew :cli:installDist first" >&2
    exit 1
fi
./gradlew -q :examples:nutrition:installDist || exit 1

KHORA_LOG="$(mktemp -d)/events.jsonl"
export KHORA_LOG
export KHORA_ACTOR=Ic

step() { printf '\n== %s\n' "$*"; }
show() { printf '$ %s\n' "$*"; }

# Runs khora assert with $1 and expects a refusal: exit 2, nothing logged.
refused() {
    local before after code
    before=$(wc -l < "$KHORA_LOG" | tr -d " ")
    show "khora assert '$1'"
    "$KHORA" assert "$1"
    code=$?
    after=$(wc -l < "$KHORA_LOG" | tr -d " ")
    echo "exit $code; log lines before $before, after $after"
    if [ "$code" -ne 2 ] || [ "$before" -ne "$after" ]; then
        echo "expected exit 2 and nothing logged" >&2
        exit 1
    fi
}

echo "log: $KHORA_LOG (empty)"

# 1. The first command on an empty log seeds the core ontology as line 1; the scope Core is in it.
step "1. the core seed"
show "khora query --type Scope"
"$KHORA" query --type Scope || exit 1
show "khora log | head -1   (cut at 160 characters)"
"$KHORA" log | head -1 | cut -c1-160

# 2. The upper sample and the Nutrition ontology, loaded as plain tuples.
step "2. load the upper and Nutrition ontologies"
show "khora assert --file examples/upper.json"
"$KHORA" assert --file examples/upper.json || exit 1
show "khora assert --file examples/nutrition/ontology.json"
"$KHORA" assert --file examples/nutrition/ontology.json || exit 1

# 3. The Nutrition example records the oatmeal through the generated Meal and Product, as system:nutrition.
step "3. record the oatmeal through the generated types"
show "record-meal Oats 100 2026-12-14T08:00:00Z"
RECORDED=$("$RECORD" Oats 100 2026-12-14T08:00:00Z) || exit 1
echo "$RECORDED"
MEAL=$(echo "$RECORDED" | awk '/^meal /{print $2}')

# 4. grams needs a Number: text is refused, naming the range.
step "4. grams as text"
refused "[[\"$MEAL\", \"grams\", {\"text\": \"сто\"}]]"

# 5. A misspelled property is unknown for Meal.
step "5. a misspelled property"
refused "[[\"$MEAL\", \"widht\", {\"number\": 3}]]"

# 6. eaten_at has maxCount 1, counting what is stored: a second one is refused.
step "6. a second eaten_at"
refused "[[\"$MEAL\", \"eaten_at\", {\"instant\": \"2026-12-14T12:00:00Z\"}]]"

# 7. Meal is subClassOf Occurrence, so asking for Occurrence finds the meal.
step "7. query by the upper class"
show "khora query --type Occurrence"
"$KHORA" query --type Occurrence || exit 1

# 8. The whole story as events: the seed, the two ontologies, the meal, and each query's Read and Answer.
step "8. the log"
show "khora log   (each line cut at 200 characters)"
"$KHORA" log | cut -c1-200
