#!/usr/bin/env bash
# The standard experiment matrix (E-TOOL-2): preset x snapshot mode x input redundancy x repetitions.
# Every run is one headless race (in-process server on free ports + bots); one CSV per bot.
#
#   tools/experiments.sh                       # full matrix: 4 presets x 3 modes x 1 redundancy x 3 reps
#   PRESETS="wifi" MODES="delta quant" REPS=1 tools/experiments.sh      # a reduced run
#   python3 tools/plot.py reports/experiments/$(date +%F)
#
# Overridable: PRESETS, MODES, REDUNDANCY, REPS (count), BOTS, LAPS, TRACK, OUT, EXTRA (more ExperimentMain args).
set -u
cd "$(dirname "$0")/.."

PRESETS=${PRESETS:-"perfect lan wifi bad"}
MODES=${MODES:-"naive quant delta"}
REDUNDANCY=${REDUNDANCY:-"3"}
REPS=${REPS:-3}
BOTS=${BOTS:-4}
LAPS=${LAPS:-1}
TRACK=${TRACK:-monza}
OUT=${OUT:-reports/experiments/$(date +%F)}
EXTRA=${EXTRA:-}

./gradlew -q --console=plain :netclient:classes || exit 1
mkdir -p "$OUT"
failed=0
total=0
for preset in $PRESETS; do
  for mode in $MODES; do
    for red in $REDUNDANCY; do
      for rep in $(seq 1 "$REPS"); do
        total=$((total + 1))
        echo "== $preset $mode r$red rep$rep"
        if ! ./gradlew -q --console=plain :netclient:runExperiment --args="--bots=$BOTS --preset=$preset \
            --snapshot-mode=$mode --laps=$LAPS --track=$TRACK --redundancy=$red --rep=$rep --out=$OUT $EXTRA" \
            > "$OUT/${preset}_${mode}_r${red}_rep${rep}.log" 2>&1; then
          echo "   FAILED (see $OUT/${preset}_${mode}_r${red}_rep${rep}.log)"
          failed=$((failed + 1))
        fi
      done
    done
  done
done
echo "$((total - failed))/$total runs finished; CSVs in $OUT"
[ "$failed" -eq 0 ]
