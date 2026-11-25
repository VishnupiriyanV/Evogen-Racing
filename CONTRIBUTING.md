# Contributing to Evogen Racing

Thanks for taking a look. The project's point is a hand-written reliable-UDP protocol, so a few rules
keep it honest. `./gradlew build` must be green before a change is merged.

## Ground rules

- **Modules.** `common`, `server` and `netclient` are pure Java and never import `com.badlogic.*`;
  only `core` and `lwjgl3` use libGDX. The server must run headless.
- **No networking or serialisation libraries.** No Netty, Kryo, Protobuf, Gson, Jackson or
  `java.io.Serializable`. Every byte is written by hand with a big-endian `ByteBuffer`.
- **Deterministic simulation.** No `float` or `double` in `common/src/main` (integer and Q16.16
  fixed point only), and no clock reads inside a simulation step. `DeterminismRulesTest` and the
  pinned `CarSimTest` hash enforce this.
- **Wire details.** Sequence numbers are `int` masked with `& 0xFFFF` and compared with
  `Seq.isMoreRecent`. Read unsigned bytes as `b.get() & 0xFF`, unsigned shorts as
  `b.getShort() & 0xFFFF`.
- **The part byte.** Every message on channels 2 and 3 starts with the weekend part code; anything
  for the wrong part is dropped and counted.
- **Retired message codes** (0x12, 0x20–0x24, 0x26) are never reused.
- **Authoritative server.** Clients send inputs and render; positions, lap times, the grid and
  points are decided on the server.
- **Threads.** No libGDX/OpenGL call off the render thread, no socket work on it. Network threads
  hand events to the render thread through `ConcurrentLinkedQueue`.
- **Time.** `System.nanoTime()` only. Simulation and prediction tick at exactly 30 Hz
  (`GameConstants.TICK_HZ`).
- **Assets are optional.** Every texture, sound and font goes through the asset services, which
  fall back to a generated placeholder (or silence). The game must run with an empty `assets/`.
- **Colour.** Pink `#FF6EA8` is reserved for network diagnostics.

## Style

Java 25. Prefer `final` classes, records for messages and events, small methods and named
constants. One public top-level class per file. Comment the *why*, not the *what*. Log with
`evogen.common.util.Log`.

## Useful commands

```bash
./gradlew build                                   # compile + all tests
./gradlew :common:test                            # fast unit tests
./gradlew :server:run --args="--calendar=monza"   # dedicated server
./gradlew :lwjgl3:run                             # the game
./gradlew :netclient:runBot --args="127.0.0.1 3"  # three headless bot drivers
```
