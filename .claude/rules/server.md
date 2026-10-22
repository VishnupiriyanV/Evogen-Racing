---
paths:
  - "server/**/*.java"
---
# Rules for `server/`

1. Never import `com.badlogic.*` or any UI toolkit. The server must run with `java -jar` on a VPS.
2. **One loop thread owns all game state.** It: receives UDP (non-blocking `DatagramChannel`),
   feeds `Connection`s, drains the TCP-lobby event queue, ticks the session at 30 Hz, sends.
   TCP lobby connections use one thread each, but they only *enqueue* events for the loop thread and
   write their own socket; they never mutate `Session` directly.
3. Fixed timestep: `sleepUntil` with `LockSupport.parkNanos` + spin for the last 2 ms (Windows timer
   resolution). Never `Thread.sleep(33)`.
4. **Per-viewer snapshots.** `RaceGame.writeSnapshotFor(viewer, out)` builds each snapshot for one
   recipient (own car at full precision, delta only against a baseline that viewer acked). Anything
   meant for one driver goes with `ctx.sendTo(playerId, ...)`; public events with `broadcast`.
5. Validate everything a client sends: right part byte, right phase, values in range. Ignore (and
   count) invalid messages; never throw from a message handler.
6. Disconnected drivers stay in the championship for its whole length; their car gets zero input
   and every part still ends on its clock. Reconnects receive full state (docs/04 §6).
7. Randomness: `SecureRandom` for session tokens; `SplittableRandom` seeded from config for everything
   else (e.g. `--calendar=random`) so test runs are reproducible.
