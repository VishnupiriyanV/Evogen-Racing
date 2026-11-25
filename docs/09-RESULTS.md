# 09 · Results and design decisions

Measured numbers from the netcode experiments, and the decisions behind the design. Unless stated
otherwise, runs used headless bots on one machine over loopback with the built-in network
conditioner (`wifi` = 150 ms RTT, 5 % loss; `bad` = 40 ms jitter, 10 % loss). See
`docs/08-TESTING.md` for how to reproduce them with `tools/experiments.sh`.

## 1. Bandwidth

| Case | Result |
|---|---|
| Full quantised snapshot, 16 cars | 210 B |
| Delta snapshot, 16 cars (acks 3 ticks late) | 121 B average, 210 B max, ≈ 3.6 kB/s per viewer at 30 Hz |
| Delta snapshot, 4 cars | ≈ 69 B (78 B full) |
| 4 bots, Monza, `perfect`, delta vs quantised | 1943 vs 2422 B/s download per client, 64.6 vs 78 B per snapshot |
| 4 bots, Monza, `wifi`, delta vs quantised | 1809 vs 2183 B/s, prediction error p95 0.70 vs 1.29 px |
| 16 bots, `wifi`, interest-management budget 100 B | 2732 B/s instead of 4386 (−38 %); remote-car jump p95 0.79 px |
| Spectator view (state frames at 10 Hz, 2 cars) | ≈ 330 B per frame, ≈ 3.3 kB/s |

A 16-car delta snapshot already fits under 200 B, so the interest-management budget only binds
below that.

## 2. Input redundancy under loss

4 bots, Monza, 25 ms one way, 5 ms jitter. Skipped and starved inputs per player per minute (from
the server's input stats); max correction is worst bot / mean of bots; upload is the median.

| Redundancy | Loss | Skipped/min | Starved/min | Max correction (px) | Upload (B/s) |
|---|---|---|---|---|---|
| 1 | 0 % | 0.0 | 3.0 | 1.8 / 1.4 | 794 |
| 1 | 5 % | 86.7 | 94.1 | 18.0 / 13.7 | 794 |
| 1 | 20 % | 292.2 | 371.1 | 39.3 / 25.4 | 794 |
| 3 | 5 % | 0.5 | 5.4 | 10.2 / 7.8 | 984 |
| 3 | 20 % | 10.2 | 25.4 | 24.0 / 18.6 | 984 |
| 5 | 5 % | 0.0 | 5.1 | 10.6 / 8.4 | 1124 |
| 5 | 20 % | 0.7 | 9.2 | 20.6 / 17.8 | 1174 |

Three redundant inputs remove almost all skipped inputs at 5 % loss for about 24 % more upload.

## 3. Interpolation delay, time dilation, contact prediction

- **Adaptive interpolation delay** (1 tick + 2 × peak inter-arrival deviation + 1 tick per 5 % loss,
  moving at most 1 tick/s, clamped to 1..12): at `wifi` a fixed 100 ms delay extrapolated in 1.6 %
  of frames, the adaptive one (≈ 152 ms) in 0.3 %; at `bad` 7.5 % vs 0.1 % (≈ 237 ms).
- **Time dilation** (the client runs its tick up to ±3 % fast or slow to keep inputs waiting in the
  server's buffer): at `wifi`, starved inputs per driver-minute went 0.67 → 0.04 with a target of
  3 waiting inputs (a target of 2 only reached 0.41). Average buffer 2.90 inputs.
- **Contact prediction** (the predictor resolves collisions against the interpolated remote cars):
  at `wifi`, corrections ≥ 4 px fell from 545 to 289 per race pair, p95 3.63 → 2.48 px, max
  16.2 → 12.0 px. The local car takes half of a predicted contact, because the remote copies are
  only estimates; full pushes made corrections 2.7× larger in wheel-to-wheel racing.
- **Congestion control** (AIMD on the snapshot rate): at 5 % loss the server backs off from
  28.7 to about 14.8 snapshots/s and download drops from 1809 to 981 B/s; prediction p95 3.3 px.

## 4. Simulation and handling

- Rain makes lap times 4.9–12.6 % slower depending on the circuit (mean +8.9 %).
- With slipstream, live bots needed 0.47–3.03 px maximum correction per race (median ≈ 1.4 px,
  including unpredicted car contact) and 0.00 px in steady state.
- The simulation is integer / Q16.16 fixed point; a pinned hash test (`CarSimTest`) proves a run is
  bit-identical on every platform.

## 5. Key decisions

- **One reliable-UDP transport, written by hand.** Four channels: control and session (reliable,
  ordered), turn events (reliable, unordered) and realtime (unreliable). Acks are per packet, so a
  reliable message is only resent if its packet was lost.
- **The part byte.** Every message on channels 2 and 3 starts with the weekend part (qualifying,
  race, sprint), so late qualifying packets are dropped harmlessly during the race.
- **Authoritative server.** Lap times, positions, the grid and points are decided on the server;
  clients send inputs only. Snapshots are written per viewer.
- **Jitter is measured as peak deviation**, not the RFC 3550 mean, which reacts too slowly to
  reach a useful delay at ±40 ms. Loss comes from the transport's acks, not from gaps between
  snapshots, because congestion control skips snapshots on purpose.
- **Remote cars inside prediction** are taken once per snapshot and moved straight on; re-reading
  them every tick made one bump push the local car again on every tick.
- **Retired message codes** (0x12, 0x20–0x24, 0x26) are never reused.
- **Early race events are kept.** Events that arrive on the unordered channel before the session's
  `PART_START` are held (at most 512), filtered by part byte, and dropped at the end of the part.
- **Only cars cast shadows on track.** Static scenery casting into the shadow map produced hard,
  straight-edged bands across the asphalt.
- **Hardening limits:** a tunnelled datagram may be at most 1472 bytes; the rendezvous helper keeps
  at most 4096 tickets and 64 TCP sockets, and a live room keeps its first address.
- **Out of scope:** Suzuka (its figure-eight crosses itself on a bridge, which a flat track cannot
  show), tyre wear and pit stops, kart mode, and an Android build.
