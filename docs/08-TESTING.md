# 08 · Testing, network diagnosis, experiments and demo — Evogen Racing

## 1. Automated tests (all run by `./gradlew build`)

| Module | Test (count) | Proves |
|---|---|---|
| common | `SeqTest` (4), `HeaderTest` (3), `AckTrackerTest` (6), `RttEstimatorTest` (3) (R) | wire basics, 16-bit wraparound, 12-byte header, RFC 6298 |
| common | `ConnectionTest` (2) (R) | 10,000 ordered + 3,000 unordered reliable messages, exactly once, at 30 % loss + dup + reorder |
| common | `FixedTrigTest` (3), `CarSimTest` (5) (R) | determinism: fixed hash, exact replay, autopilot finishes |
| common | `TracksTest` (7) | every circuit: no shortcuts between road segments, grid slots and checkpoints on the road, braking autopilot finishes under the cap |
| common | `RaceCodecTest` (8) | snapshot sizes (45 B fixed part), delta encoding, naive float bits, INPUT_CMD, EV_LAP round trip |
| common | `SessionCodecTest` (13), `LobbyCodecTest` (7) | every session/lobby message round-trips at its field maxima; golden bytes for JOIN_REQ, PlayerInfo, PART_START |
| common | `ScoringTest` (4), `ByteIOTest` (5), `TcpFramesTest` (3), `ConditionerTest` (7) | F1 points 25/18/…/1, tie ranking; unsigned I/O; TCP framing; conditioner statistics |
| server | `RaceGameTest` (9) | four cars finish in order, countdown ignores input, time cap, skipped/starved inputs, delta only after ack, every lap timed and broadcast, qualifying ranks by best lap with ghost cars, part code on events |
| server | `SessionTest` (17) | lobby admission and rejects, countdown cancel, full championship (standings → qualifying → grid → race → points → final → lobby), qualifying skipped with `--quali-seconds=0`, stale qualifying inputs rejected in the race, timeouts, reconnect catch-up |
| netclient | `RacePredictorTest` (4), `SnapshotBufferTest` (4) | prediction + reconciliation converge; interpolation, dead reckoning, freeze |
| netclient | `NetMetricsTest` (7), `JoinLinkTest` (5) | rates, loss window, jitter; invite codes and `evogen://` links |
| netclient | `ClientServerIT` (2, tagged `slow`, ~2 min) | a real server + two bots play qualifying, race and podium back to the lobby; the same with one bot tunnelled over TCP |

(R) = shipped in `docs/reference/tests`, copied verbatim.

Quick loops: `./gradlew :common:test` (seconds), `./gradlew :server:test`, `./gradlew :netclient:test`.

## 2. Manual test scripts

**Smoke (3 minutes, after every change that touches the flow):**
1. `./gradlew :lwjgl3:run` → PLAY → name → leave all four calendar chips on, or tick just one track
   for a short run → **HOST GAME**.
2. Lobby: **Add bot** (or F8) ×3 → **I'M READY**.
3. Standings (round 1 of N, next-track card) → **qualifying**: session clock counts down, timing tower
   shows NO TIME then best laps, PERSONAL BEST / PROVISIONAL POLE lower thirds, cars pass through
   each other, DRS AVAILABLE only once the clock runs.
4. Classification "STARTING GRID": P1…P4 with best laps, fastest in violet.
5. **Race**: five start lights, you start from your qualifying slot, cars collide, gaps in the tower,
   engine pitch follows speed, tyres squeal in hard corners.
6. Classification: positions, best laps, +25/+18/… fly into the totals → Standings for the next round.
7. After the last round: championship podium "<NAME> IS CHAMPION!" → back to the lobby.
F3 open the whole time; no exceptions in the console or `logs/client-*.log`.

**Impairment sweep:** repeat the smoke at each F5 preset (perfect → 50 ms / 1 % → 150 ms / 5 % →
250 ms / 10 % + reorder). Nothing may get stuck; your car must stay instant; remote cars smooth up to
`wifi`. Note RTT, loss and anything ugly in `docs/STATUS.md`.

**TCP toggle:** at `wifi`, press F6 mid-race. The netgraph shows TCP; remote cars stutter after each
loss (head-of-line blocking). F6 again → UDP → smooth.

**Two machines (each milestone):** server + client on A, client on B, bots fill the rest. Then swap.
Also run a dedicated server (`./gradlew :server:run --args="--calendar=monza --quali-seconds=20"`)
and have both machines JOIN it.

**Reconnect mid-race:** during the race, close client B; relaunch and JOIN the same invite. It must
take back the same seat within 10 s, land on the race with the right track, and its next snapshot
must be full (F4: `undecodable` stays 0). Also pull B's network for 3 s: the car repeats its last input
while the server starves, then B catches up without a relaunch (pull it for > 5 s and the seat shows
offline and the car coasts). Repeat during qualifying and during standings.

## 3. Network diagnosis order (never skip a step)

1. **Find the host's address.** The lobby invite card shows it. Otherwise `ip -4 addr` (Linux) /
   `ipconfig` (Windows) on the server machine.
2. **Ping it** from the client machine: `ping <server-ip>`. No reply → the two machines cannot reach
   each other. On campus, hotel and guest Wi-Fi this is usually **client isolation**: no setting on
   your PC fixes it. Use a phone hotspot, your own switch, or Tailscale.
3. **Firewall on the host** (and on any machine running a server):
   - Windows (elevated prompt):
     ```
     netsh advfirewall firewall add rule name="Evogen UDP" dir=in action=allow protocol=UDP localport=47000 profile=any
     netsh advfirewall firewall add rule name="Evogen TCP" dir=in action=allow protocol=TCP localport=47001 profile=any
     ```
     Set the Wi-Fi to **Private** (Settings → Network & internet → Wi-Fi → the network → Network profile
     type). Delete any red *block* rule for EvogenRacing or `java` under Inbound Rules (made by
     clicking Cancel on the first-run popup). Third-party antivirus firewalls need their own allow rule.
   - Linux with ufw: `sudo ufw allow 47000/udp && sudo ufw allow 47001/tcp`
     (or `sudo ufw disable` for the session and `sudo ufw enable` after). firewalld:
     `sudo firewall-cmd --add-port=47000/udp --add-port=47001/tcp`.
4. **Headless bot from the client machine:** `./gradlew :netclient:runBot --args="<server-ip> 1"`.
   It joins → the network is fine and the problem is in the client UI or its settings.
5. Only then the full client.

## 4. CSV schema (F7, one row per client tick, `logs/client-<time>.csv`)

```
t_ms,tick,game,preset,transport,snapshot_mode,interp_delay_ms,
rtt_ms,rttvar_ms,jitter_ms,loss_out_pct,loss_in_pct,
bytes_in_s,bytes_out_s,pkts_in_s,pkts_out_s,resends,dupes,ooo,undecodable,
pred_err_px,max_corr_px,pending_inputs,snap_buffer,extrapolating,snapshot_bytes,prediction,jump_near_px,jump_far_px
```
`jump_near_px` / `jump_far_px` are written by the headless experiment bots only (empty in client CSVs):
the mean visible jump of remote cars within / beyond 600 px when a new sample for them arrives.
`game` holds the weekend part on track (`QUALIFYING` / `RACE`), empty elsewhere. `t_ms` from
`nanoTime` since capture start. Counters are cumulative; rates are the latest 250 ms sample.
`pred_err_px` = last reconciliation correction; `snapshot_bytes` = size of the newest snapshot
datagram. `prediction` = `on` / `off` (P key, E-POL-1). Unknown values: empty cell.

**Automated runs (E-TOOL-2):** `./gradlew :netclient:runExperiment --args="--bots=4 --preset=wifi
--snapshot-mode=delta --laps=1"` runs one headless race (in-process server on free ports, bots with a
client-side preset) and writes `reports/experiments/<date>/<preset>_<mode>_r<k>[_<tag>]_rep<n>_bot<i>.csv`.
`tools/experiments.sh` runs the matrix (env `PRESETS MODES REDUNDANCY REPS BOTS LAPS TRACK OUT EXTRA`);
`python3 tools/plot.py reports/experiments/<date>` writes `experiment_r<k>.png` and `summary.csv`.
Extra server options go through `--server=--opt=value`, a condition name through `--tag=`.

`tools/plot.py <csv> [<csv> ...] [--label a,b]` draws RTT/jitter, loss, bandwidth and prediction
correction over time, and a box plot of `pred_err_px` per file, into `reports/figures/`
(`pip install matplotlib`). Report **median and p95**, never the mean.

## 5. Experiments

Run each with bots filling the other seats, one track (`--calendar=monza`), at least 60 s per
condition, one CSV per condition (F7). Server presets with `--conditioner=…`; client presets with F5.
Put the condition in the CSV file name.

| # | Question | Conditions | Plot |
|---|---|---|---|
| 1 | Does prediction hide latency? | presets perfect / lan / wifi / bad; prediction on vs off (the P debug key, task E-POL-1 in docs/07) | perceived input lag & `pred_err_px` vs RTT |
| 2 | Smoothness vs interpolation delay | `[` / `]` at 0 / 33 / 100 / 200 ms, `wifi` preset | `extrapolating` fraction and visible jumps vs delay |
| 3 | What does encoding save? | `--snapshot-mode=naive`, `quant`, `delta` at `perfect`, 4 cars | `bytes_in_s` and `snapshot_bytes` bar chart (expected ≈ 3.2 / 2.3 / 2.1 kB/s) |
| 4 | Recovery after a blackout | disable the client's network for 2 s mid-race | time until `extrapolating` returns to 0; first snapshot after is full |
| 5 | TCP vs UDP | same race, `wifi` (5 % loss), F6 TCP vs UDP | remote-car smoothness and `pred_err_px` over time — the headline figure |
| 6 | Qualifying vs race traffic | the same track, qualifying (ghosts) vs race (collisions) | `pred_err_px` p95: contacts are not predicted, so the race shows larger corrections |

One paragraph per experiment: setup, figure, median/p95, interpretation, limitation.

## 6. Demo script (≈ 6 minutes, rehearse twice on the demo hardware)

1. (30 s) Architecture slide: authoritative server, 12-byte header, the part byte, the weekend FSM.
2. (45 s) Host on machine A with a two-track calendar; machine B joins with the invite code; add two
   bots. F3 netgraph on: RTT, heartbeats, bandwidth.
3. (60 s) Qualifying: cars leave the paddock beside the start straight, lap times arrive as reliable `EVENT LAP` messages, the timing
   tower re-sorts. Point at the classification screen: the server's grid.
4. (90 s) Race: start lights, F4 ghost at `perfect`, then F5 to `wifi` — own car still instant, ghost
   lags, Δ small; remote cars smooth. F6 to TCP → stutter; back to UDP → smooth.
5. (30 s) Classification and standings: F1 points, championship table, next-track card.
6. (30 s) Wireshark with `tools/evogen.lua`: filter `evogen`, show SNAPSHOT with the DELTA flag and
   the part byte.
7. (15 s) Podium. Close with the bandwidth table and the TCP-vs-UDP figure.

**Kit:** packaged zips unzipped on every machine (no Java needed); the firewall rules already added;
your own hotspot or switch; figures pre-rendered; a 90-second screen recording of step 4 as the
fallback; the printed header layout.
