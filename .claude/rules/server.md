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
4. **Per-viewer information.** `Minigame.writeSnapshotFor(viewer, out)` and any message carrying
   hidden state must be built per recipient. A dig result, a hidden hand or an out-of-sight player is
   simply not written. Send private facts with `ctx.sendTo(playerId, ...)` — never `broadcast`.
5. Validate everything a client sends: right game id, right phase, it is that player's turn, values
   in range. Ignore (and count) invalid messages; never throw from a message handler.
6. Disconnected players stay in the session for its whole length; games must handle a seat whose
   player is disconnected (auto-action or idle). Reconnects receive full state.
7. Randomness: `SecureRandom` for anything players could dispute (roulette seed, nonces);
   `SplittableRandom` seeded from config for everything else so test runs are reproducible.
