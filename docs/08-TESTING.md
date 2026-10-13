# 08 · Testing, network diagnosis, experiments and demo

## 1. Automated tests (all run by `./gradlew build`)

| Module | Test | Proves |
|---|---|---|
| common | `SeqTest`, `HeaderTest`, `AckTrackerTest`, `RttEstimatorTest` (R) | wire basics, wraparound, 12-byte header, RFC 6298 |
| common | `ConnectionTest` (R) | 10,000 ordered + 3,000 unordered reliable messages, exactly once, at 30 % loss + dup + reorder |
| common | `FixedTrigTest`, `CarSimTest` (R) | determinism: fixed hash, exact replay, autopilot finishes |
| common | `RouletteRngTest` (R) | commit–reveal, tamper detection, unbiased draws |
| common | `ByteIOTest`, `ScoringTest`, `LobbyCodecTest`, `SessionCodecTest`, `ConditionerTest`, game codec tests | every message round-trips; conditioner statistics |
| server | `SessionTest`, `RouletteGameTest`, `GoldRushGameTest`, `NeonRaceGameTest` | FSM, rules, hidden-state never broadcast |
| netclient | `NetMetricsTest`, `RouletteVerifierTest`, `RacePredictorTest`, `SnapshotBufferTest`, `ClientServerIT` | client logic, a real server + bots end to end |

(R) = shipped in `docs/reference/tests`, already passing.

## 2. Manual test scripts

**Smoke (every task from T06 on, 3 minutes):** HOST → F8 ×3 → Ready → play the playlist → Final →
Lobby. F3 open the whole time. No exceptions in the console.

**Impairment sweep (after T07, T09, T10):** repeat the smoke at each F5 preset. Nothing may get
stuck. Note RTT, loss and anything ugly in `docs/STATUS.md`.

**Two machines (each milestone):** server + client on A, client on B, bots fill the rest. Then swap.

**Reconnect:** mid-game, close client B; relaunch; it must rejoin the same seat in ≤ 10 s with correct
state. Also pull B's network cable for 3 s (seat should show OFFLINE, then come back without relaunch).

## 3. Network diagnosis order (never skip a step)

1. `ipconfig` on the server machine → note the IPv4 of the LAN adapter (the lobby screen also shows it).
2. `ping <server-ip>` from the client machine. Fails → not the same network / client isolation
   (campus and guest Wi-Fi). Use your own hotspot or a switch.
3. Firewall rules on **both** machines (elevated prompt):
   ```
   netsh advfirewall firewall add rule name="MiniParty UDP" dir=in action=allow protocol=UDP localport=47000 profile=any
   netsh advfirewall firewall add rule name="MiniParty TCP" dir=in action=allow protocol=TCP localport=47001 profile=any
   ```
   The client receives UDP on an ephemeral port; if replies never arrive, also allow `java.exe` on
   all profiles (Windows Defender Firewall → Allow an app → tick Private **and** Public).
4. Run the server, then a bot from the client machine: `./gradlew :netclient:runBot --args="<server-ip> 1"`.
   Joins → the network is fine and the problem is in the client UI.
5. Only then the full client.

## 4. CSV schema (F7, one row per client tick, `logs/client-<time>.csv`)

```
t_ms,tick,game,preset,transport,snapshot_mode,interp_delay_ms,
rtt_ms,rttvar_ms,jitter_ms,loss_out_pct,loss_in_pct,
bytes_in_s,bytes_out_s,pkts_in_s,pkts_out_s,resends,dupes,ooo,undecodable,
pred_err_px,max_corr_px,pending_inputs,snap_buffer,extrapolating,snapshot_bytes
```
`t_ms` from `nanoTime` since capture start. Counters are cumulative; rates are the latest 250 ms
sample. `pred_err_px` = last reconciliation correction. `snapshot_bytes` = size of the newest
snapshot datagram. Unknown values: empty cell.

`tools/plot.py <csv> [<csv> ...] [--label a,b]` draws: RTT/jitter over time, loss over time,
bandwidth over time, prediction correction over time, and a box plot of `pred_err_px` per file —
written to `reports/figures/`. Report **median and p95**, never the mean (the script prints both).

## 5. The five experiments (Sat 24 – Mon 26 Oct, you run them)

Run each with bots filling the other seats, at least 60 s per condition, one CSV per condition.
Server presets with `--conditioner=…`; client presets with F5; label the CSV file names.

| # | Question | Conditions | Plot |
|---|---|---|---|
| 1 | Does prediction hide latency? | added RTT 0 / 50 / 100 / 200 / 400 ms (server `--conditioner` variants or client presets), prediction on vs off (add a hidden key `P` in T12 that makes the client draw the authoritative own car instead of the predicted one) | perceived input lag & `pred_err_px` vs RTT |
| 2 | Smoothness vs added delay | interpolation delay 0 / 50 / 100 / 200 ms (`[`/`]`) at `wifi` | `extrapolating` fraction and correction jumps vs delay |
| 3 | What does encoding save? | `--snapshot-mode=naive`, `quant`, `delta` at `perfect` | `bytes_in_s` and `snapshot_bytes` bar chart |
| 4 | Recovery after a blackout | disable the network adapter for 2 s mid-race, with and without full-snapshot fallback (temporarily set the delta window to unlimited for "without") | time until `extrapolating` returns to 0 |
| 5 | TCP vs UDP | same race, 3 % loss, F6 TCP vs UDP | `pred_err_px` / remote-car error over time — the headline figure |

Write one paragraph per experiment: setup, figure, median/p95, interpretation, limitation.

## 6. Demo script (≈ 6 minutes, rehearse twice on lab hardware)

1. (30 s) Architecture slide: authoritative server, 12-byte header handout.
2. (60 s) Lobby: two real machines + 2 bots. F3 netgraph on. Point at RTT and heartbeats.
3. (60 s) Roulette: play a cylinder; show VERIFIED; explain commit-before-nonce. Mention the tamper run.
4. (45 s) Gold Rush: F4 "what the server told me"; show the Wireshark screenshot.
5. (90 s) Neon Race: F4 ghost at `perfect`, then F5 to `wifi` — local car still instant, ghost lags,
   Δ readout small; remote cars smooth. F6 to TCP at 5 % loss → stutter; back to UDP → smooth.
6. (30 s) Podium. Close with the bandwidth table and the TCP-vs-UDP figure.

**Kit:** jars copied locally on every machine; `run-server.bat`/`run-client.bat` with the IP filled
in; your own hotspot or switch + cables; figures pre-rendered; a 90-second screen recording of
step 5 as the fallback; the printed header layout.
