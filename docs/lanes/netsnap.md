# Lane netsnap — E-TOOL-2, E-NET-2, E-NET-3, E-NET-4, E-NET-5, E-NET-6

Branch `lane-netsnap` (from `evogen-racing` a3f66f5). The merger copies these sections into docs/STATUS.md.

## Done
- E-TOOL-2
- E-NET-2
- E-NET-3

## Log
2026-10-24 E-TOOL-2 — ExperimentMain (in-process server on port 0, --quali-seconds=0, server conditioner perfect, preset applied client-side per bot like F5, 30 Hz CSV rows with the exact EvogenGame.writeCsvRow columns, exits 1 on timeout), `:netclient:runExperiment`, tools/experiments.sh (preset x mode x redundancy x reps, env-overridable), tools/plot.py directory mode (experiment_r<k>.png 2x2 bars with stdev error bars + summary.csv). Acceptance run `--bots=4 --preset=wifi --snapshot-mode=delta --laps=1`: 87.8 s inside the JVM, 105 s wall including Gradle (< 3 min), 4 CSVs of 3145 rows. Reduced matrix (perfect/wifi x quant/delta x 2 reps): 8/8 runs, 86–105 s each, PNG + summary written. Found and fixed: under loss a bot could drop EVENT TRACK (channel 2) that arrived before PART_START (channel 1), so it never drove.

2026-10-24 E-NET-2 — SnapshotPriority (per viewer x car integer accumulator, weights 1 / +4 within 600 px track distance / +2 up to 480 px ahead / +4 running-order neighbour; two nearest always, starvation guard 10 ticks, then by accumulator inside the budget after delta encoding), RaceGame sentMask ring so deltas only use cars the baseline carried, --snapshot-budget (default 400, whole datagram) and --priority=on|off, RaceCodec send-mask overload + remoteBytes + SNAPSHOT_FIXED_BYTES, SnapshotBuffer per-car dead-reckoning limit = own interval + 1 (7.5..12 ticks). SnapshotPriorityTest: 100 B budget, 15 remotes: nearest two every tick, every car within 10 ticks, RaceGame 16 cars averages 96.4 B and every delta decodes bit-exact. Experiment 16 bots, wifi, Monza 1 lap, 2 reps: see Measurements. Found and fixed in the bots: snapshots that arrived before EVENT TRACK / PART_START were dropped but acked, so deltas against them were undecodable (136-208 per bot per race); now 0.

2026-10-25 E-NET-3 — RaceCodec.MAX_INPUTS 3 -> 8 (wire max) + DEFAULT_INPUT_REDUNDANCY 3, RacePredictor.recentInputs(..., n), client launch flag --input-redundancy=N (netgraph "in xN"), bots/ExperimentMain --redundancy=1..8 and --loss=PCT (25 ms one way, 5 ms jitter, PCT loss both ways), RaceGame per-player skipped/starved logged every 10 s and at part end. RaceGameTest: every-5th-packet loss (20 %) with redundancy 3 -> 0 skipped (redundancy 1 -> 180); random 20 % loss over 900 ticks -> 6 skipped with redundancy 3, exactly the 6 inputs lost in all three copies (150 with redundancy 1). Measured table (16 runs, 4 bots, Monza 1 lap) in Measurements; default stays 3.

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
- 2026-10-25 — E-NET-3: default redundancy stays 3. From the table: at 5 % loss 3 copies leave 0.5 skipped inputs/min (vs 87 with 1 copy and 3.8 with 2) for +190 B/s over redundancy 1; 5 copies remove the last skips up to 20 % loss but cost another ~140-190 B/s upload and do not lower the worst correction (it is dominated by lost snapshots and contacts). A lossy link can use `--input-redundancy=5`.
- 2026-10-25 — E-NET-3: card says "with 20 % random packet loss and redundancy 3, skipped stays 0". With independent random loss an input is lost whenever 3 packets in a row are (0.8 % of ticks at 20 %), so the test asserts 0 for an evenly spread 20 % pattern and, for random loss, that skips never exceed the inputs whose every copy was lost.
- 2026-10-25 — E-NET-3: the client keeps the setting in DebugFlags.inputRedundancy (set by EvogenGame from the launch flag) and RaceView passes it to recentInputs; DebugFlags and RaceView are outside the card's file list (needed: RaceView is where INPUT_CMD is built).

## Measurements
- 2026-10-24 — E-TOOL-2 reduced matrix, 4 bots, Monza 1 lap, race rows, mean ± stdev of 2 reps (bots average): perfect delta 1943 B/s in, 64.6 B snapshots, RTT 19 ms, pred p95 0.31 px; perfect quant 2422 B/s, 78 B; wifi delta 1809 B/s, 63.6 B, RTT 169 ms, pred p95 0.70 px; wifi quant 2183 B/s, 78 B, pred p95 1.29 px; extrapolating 0 % of ticks in all four (100 ms delay). Machine shared with other lanes' builds.
- 2026-10-24 — E-NET-2, 16 bots, wifi (150 ms / 5 %), Monza 1 lap, race rows, mean of 2 reps: delta priority off 4386 B/s in (snapshot median 154 B), budget 400 4382 B/s (154 B), budget 200 4418 B/s (154 B — a 16-car delta snapshot is already under 200 B, so 200 does not bind), budget 100 2732 B/s (98 B, -38 %); quant off 5876 B/s (210 B), quant budget 200 5568 B/s (199 B). Remote-car jump on a new sample: near cars 0.00 px everywhere except budget 100 (mean 0.20, p95 0.79 px); far cars 0.00 off/400/200, quant-200 mean 0.05 p95 0.20 px, budget 100 mean 3.36 p95 12.38 px. Rows with any remote extrapolating: 0.01 % off, 5.1 % quant-200, 79.8 % budget 100. undecodable 0 in every run; prediction p95 1.4-1.6 px (contacts). Machine shared with other lanes.
- 2026-10-25 — E-NET-3, 4 bots, Monza 1 lap, --loss=PCT both directions (25 ms one way, 5 ms jitter), delta, 1 run per cell (after merging evogen-racing: drift, slipstream, E-NET-7 congestion control). Skipped/starved per player per minute from the server's input stats; max correction = worst bot / mean of bots; upload = median bytes_out_s:

| redundancy | loss % | skipped / min | starved / min | max correction px | upload B/s |
|---|---|---|---|---|---|
| 1 | 0 | 0.0 | 3.0 | 1.8 / 1.4 | 794 |
| 1 | 5 | 86.7 | 94.1 | 18.0 / 13.7 | 794 |
| 1 | 10 | 165.8 | 190.6 | 18.0 / 15.2 | 794 |
| 1 | 20 | 292.2 | 371.1 | 39.3 / 25.4 | 794 |
| 2 | 0 | 0.0 | 3.0 | 2.8 / 1.7 | 889 |
| 2 | 5 | 3.8 | 8.4 | 12.0 / 7.5 | 889 |
| 2 | 10 | 16.9 | 23.8 | 12.0 / 9.4 | 889 |
| 2 | 20 | 52.9 | 74.7 | 29.9 / 20.8 | 889 |
| 3 | 0 | 0.0 | 3.0 | 2.0 / 1.3 | 984 |
| 3 | 5 | 0.5 | 5.4 | 10.2 / 7.8 | 984 |
| 3 | 10 | 2.8 | 7.8 | 12.0 / 9.0 | 984 |
| 3 | 20 | 10.2 | 25.4 | 24.0 / 18.6 | 984 |
| 5 | 0 | 0.0 | 2.8 | 1.9 / 1.2 | 984 |
| 5 | 5 | 0.0 | 5.1 | 10.6 / 8.4 | 1124 |
| 5 | 10 | 0.0 | 8.8 | 16.7 / 14.6 | 1174 |
| 5 | 20 | 0.7 | 9.2 | 20.6 / 17.8 | 1174 |

(at 0 % loss redundancy 5 costs no more than 3: only ~3 inputs are pending at a 50 ms RTT.)
- 2026-10-24 — after merging evogen-racing (E-NET-7 congestion control): 4 bots, wifi, delta: snapshots arrive at 14.8 pkts/s instead of 28.7 (AIMD halves the rate at 5 % loss), download 981 B/s instead of 1809, RTT 190 ms, extrapolating 1.5 % of rows, prediction p95 3.3 px. The E-NET-2 numbers above were measured before that merge.

## Human checks
- (none for E-TOOL-2)
- E-NET-3 🧑: none (all checks automated).
- E-NET-2 🧑: at `--snapshot-budget=200` (and 100) the nearest cars still look smooth in the client; far cars may step.
