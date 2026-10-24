# Lane netsnap — E-TOOL-2, E-NET-2, E-NET-3, E-NET-4, E-NET-5, E-NET-6

Branch `lane-netsnap` (from `evogen-racing` a3f66f5). The merger copies these sections into docs/STATUS.md.

## Done
- E-TOOL-2
- E-NET-2

## Log
2026-10-24 E-TOOL-2 — ExperimentMain (in-process server on port 0, --quali-seconds=0, server conditioner perfect, preset applied client-side per bot like F5, 30 Hz CSV rows with the exact EvogenGame.writeCsvRow columns, exits 1 on timeout), `:netclient:runExperiment`, tools/experiments.sh (preset x mode x redundancy x reps, env-overridable), tools/plot.py directory mode (experiment_r<k>.png 2x2 bars with stdev error bars + summary.csv). Acceptance run `--bots=4 --preset=wifi --snapshot-mode=delta --laps=1`: 87.8 s inside the JVM, 105 s wall including Gradle (< 3 min), 4 CSVs of 3145 rows. Reduced matrix (perfect/wifi x quant/delta x 2 reps): 8/8 runs, 86–105 s each, PNG + summary written. Found and fixed: under loss a bot could drop EVENT TRACK (channel 2) that arrived before PART_START (channel 1), so it never drove.

2026-10-24 E-NET-2 — SnapshotPriority (per viewer x car integer accumulator, weights 1 / +4 within 600 px track distance / +2 up to 480 px ahead / +4 running-order neighbour; two nearest always, starvation guard 10 ticks, then by accumulator inside the budget after delta encoding), RaceGame sentMask ring so deltas only use cars the baseline carried, --snapshot-budget (default 400, whole datagram) and --priority=on|off, RaceCodec send-mask overload + remoteBytes + SNAPSHOT_FIXED_BYTES, SnapshotBuffer per-car dead-reckoning limit = own interval + 1 (7.5..12 ticks). SnapshotPriorityTest: 100 B budget, 15 remotes: nearest two every tick, every car within 10 ticks, RaceGame 16 cars averages 96.4 B and every delta decodes bit-exact. Experiment 16 bots, wifi, Monza 1 lap, 2 reps: see Measurements. Found and fixed in the bots: snapshots that arrived before EVENT TRACK / PART_START were dropped but acked, so deltas against them were undecodable (136-208 per bot per race); now 0.

## Decisions
- 2026-10-24 — E-TOOL-2: netclient now depends on `:server` with `implementation` (was test-only): ExperimentMain starts the server in-process. No cycle: server depends only on common.
- 2026-10-24 — E-TOOL-2: extra files touched (approved plan): RaceBotBrain (ServerClock, default 3-tick interp delay, snapshot bytes / undecodable counters, csvExtras() in RaceView's order; driving unchanged) and BotClient (metrics(), setPreset() kept across reconnects, onTrackPart(), csvExtras() published by the bot thread through a volatile field).
- 2026-10-24 — E-TOOL-2: BotClient keeps channel-2 messages that arrive before PART_START (up to 32) and replays them to the new brain. **The libGDX client has the same race** (EvogenGame.routeMessage drops game messages until GameScreen exists): a lost-then-resent PART_START at wifi/bad can leave the client without EVENT TRACK. Not fixed here (core is outside this lane); flagged for the merger.
- 2026-10-24 — E-TOOL-2: the CSV `snapshot_mode` column holds the server's configured mode (the client still writes a hard-coded "delta").
- 2026-10-24 — E-TOOL-2: `--tag=name` adds a condition tag to the file stem (`wifi_delta_r3_<tag>_rep1_bot0.csv`); plot.py shows it after the mode, so later experiments (budget, interp delay, dilation) reuse the same pipeline.
- 2026-10-24 — matplotlib cannot be pip-installed on this machine's Python 3.15 (no wheels; source build hangs). Plots were made with `uv run --no-project --python 3.13 --with matplotlib python tools/plot.py <dir>`.
- 2026-10-24 — E-NET-2: the two nearest cars are always sent (not only weighted): with a pure accumulator, far cars that wait a few ticks overtake the nearest cars' per-tick weight and the "nearest every tick" criterion fails. The starvation guard may exceed the budget (it beats the budget by spec).
- 2026-10-24 — E-NET-2: a snapshot that leaves a car out does not carry it at all; the client's decoded row has no entry for it and SnapshotBuffer interpolates per car between that car's own samples (RaceCodec.read unchanged: "keeps the previous value" = SnapshotBuffer.latest).
- 2026-10-24 — E-NET-2: the budget counts the whole SNAPSHOT datagram (12 B header + 45 B fixed part incl. header = RaceCodec.SNAPSHOT_FIXED_BYTES), the same number the CSV's snapshot_bytes shows.
- 2026-10-24 — E-NET-2: ServerConfig record gained two components (snapshotBudget, priority) — merger: other lanes may also have added components; keep all.
- 2026-10-24 — E-NET-2: bot CSVs gain two columns at the end, jump_near_px / jump_far_px (the visible jump of a remote car at render time when a new sample for it arrives; near = within 600 px). CsvLogger.COLUMNS 26 -> 28; the client leaves them empty. Merger: evogen-racing added a 27th `prediction` column — put the two jump columns after it.
- 2026-10-24 — E-NET-2: BotClient now also buffers channel-3 messages before PART_START (128 max) and RaceBotBrain decodes/stores snapshots before EVENT TRACK. **The libGDX client drops snapshots that arrive before GameScreen exists too** (EvogenGame.routeMessage); at wifi this can cause a run of undecodable deltas until a full snapshot. Not fixed (core outside this lane).

## Measurements
- 2026-10-24 — E-TOOL-2 reduced matrix, 4 bots, Monza 1 lap, race rows, mean ± stdev of 2 reps (bots average): perfect delta 1943 B/s in, 64.6 B snapshots, RTT 19 ms, pred p95 0.31 px; perfect quant 2422 B/s, 78 B; wifi delta 1809 B/s, 63.6 B, RTT 169 ms, pred p95 0.70 px; wifi quant 2183 B/s, 78 B, pred p95 1.29 px; extrapolating 0 % of ticks in all four (100 ms delay). Machine shared with other lanes' builds.
- 2026-10-24 — E-NET-2, 16 bots, wifi (150 ms / 5 %), Monza 1 lap, race rows, mean of 2 reps: delta priority off 4386 B/s in (snapshot median 154 B), budget 400 4382 B/s (154 B), budget 200 4418 B/s (154 B — a 16-car delta snapshot is already under 200 B, so 200 does not bind), budget 100 2732 B/s (98 B, -38 %); quant off 5876 B/s (210 B), quant budget 200 5568 B/s (199 B). Remote-car jump on a new sample: near cars 0.00 px everywhere except budget 100 (mean 0.20, p95 0.79 px); far cars 0.00 off/400/200, quant-200 mean 0.05 p95 0.20 px, budget 100 mean 3.36 p95 12.38 px. Rows with any remote extrapolating: 0.01 % off, 5.1 % quant-200, 79.8 % budget 100. undecodable 0 in every run; prediction p95 1.4-1.6 px (contacts). Machine shared with other lanes.

## Human checks
- (none for E-TOOL-2)
- E-NET-2 🧑: at `--snapshot-budget=200` (and 100) the nearest cars still look smooth in the client; far cars may step.
