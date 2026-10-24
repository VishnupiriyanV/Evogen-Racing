# Lane netsnap — E-TOOL-2, E-NET-2, E-NET-3, E-NET-4, E-NET-5, E-NET-6

Branch `lane-netsnap` (from `evogen-racing` a3f66f5). The merger copies these sections into docs/STATUS.md.

## Done
- E-TOOL-2

## Log
2026-10-24 E-TOOL-2 — ExperimentMain (in-process server on port 0, --quali-seconds=0, server conditioner perfect, preset applied client-side per bot like F5, 30 Hz CSV rows with the exact EvogenGame.writeCsvRow columns, exits 1 on timeout), `:netclient:runExperiment`, tools/experiments.sh (preset x mode x redundancy x reps, env-overridable), tools/plot.py directory mode (experiment_r<k>.png 2x2 bars with stdev error bars + summary.csv). Acceptance run `--bots=4 --preset=wifi --snapshot-mode=delta --laps=1`: 87.8 s inside the JVM, 105 s wall including Gradle (< 3 min), 4 CSVs of 3145 rows. Reduced matrix (perfect/wifi x quant/delta x 2 reps): 8/8 runs, 86–105 s each, PNG + summary written. Found and fixed: under loss a bot could drop EVENT TRACK (channel 2) that arrived before PART_START (channel 1), so it never drove.

## Decisions
- 2026-10-24 — E-TOOL-2: netclient now depends on `:server` with `implementation` (was test-only): ExperimentMain starts the server in-process. No cycle: server depends only on common.
- 2026-10-24 — E-TOOL-2: extra files touched (approved plan): RaceBotBrain (ServerClock, default 3-tick interp delay, snapshot bytes / undecodable counters, csvExtras() in RaceView's order; driving unchanged) and BotClient (metrics(), setPreset() kept across reconnects, onTrackPart(), csvExtras() published by the bot thread through a volatile field).
- 2026-10-24 — E-TOOL-2: BotClient keeps channel-2 messages that arrive before PART_START (up to 32) and replays them to the new brain. **The libGDX client has the same race** (EvogenGame.routeMessage drops game messages until GameScreen exists): a lost-then-resent PART_START at wifi/bad can leave the client without EVENT TRACK. Not fixed here (core is outside this lane); flagged for the merger.
- 2026-10-24 — E-TOOL-2: the CSV `snapshot_mode` column holds the server's configured mode (the client still writes a hard-coded "delta").
- 2026-10-24 — E-TOOL-2: `--tag=name` adds a condition tag to the file stem (`wifi_delta_r3_<tag>_rep1_bot0.csv`); plot.py shows it after the mode, so later experiments (budget, interp delay, dilation) reuse the same pipeline.
- 2026-10-24 — matplotlib cannot be pip-installed on this machine's Python 3.15 (no wheels; source build hangs). Plots were made with `uv run --no-project --python 3.13 --with matplotlib python tools/plot.py <dir>`.

## Measurements
- 2026-10-24 — E-TOOL-2 reduced matrix, 4 bots, Monza 1 lap, race rows, mean ± stdev of 2 reps (bots average): perfect delta 1943 B/s in, 64.6 B snapshots, RTT 19 ms, pred p95 0.31 px; perfect quant 2422 B/s, 78 B; wifi delta 1809 B/s, 63.6 B, RTT 169 ms, pred p95 0.70 px; wifi quant 2183 B/s, 78 B, pred p95 1.29 px; extrapolating 0 % of ticks in all four (100 ms delay). Machine shared with other lanes' builds.

## Human checks
- (none for E-TOOL-2)
