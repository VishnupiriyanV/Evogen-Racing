# docs/reference — verified source code

Everything here was compiled and run before it was handed to you: **29 JUnit tests pass**, and two
separate JVMs produced the identical car-state hash (`CarSimTest.matchesKnownHash`). The agent must
**copy these files verbatim** (task T01) instead of re-deriving them.

| Reference file | Copy to |
|---|---|
| `common/net/{Header,Seq,AckTracker,RttEstimator,Connection}.java` | `common/src/main/java/party/common/net/` |
| `common/math/{Fixed,FixedTrig}.java` | `common/src/main/java/party/common/math/` |
| `common/game/race/{Buttons,Track,Tracks,CarState,CarSim}.java` | `common/src/main/java/party/common/game/race/` |
| `common/game/roulette/RouletteRng.java` | `common/src/main/java/party/common/game/roulette/` |
| `tests/*Test.java` | `common/src/test/java/<package declared in the file>/` |
| `tools/plot.py` | `tools/plot.py` (T12) — tested on CSVs in the docs/08 schema |
| `tools/miniparty.lua` | `tools/miniparty.lua` (T12) — Wireshark dissector |
| `track_preview.png` | (picture of the Neon Loop for humans; drawn y-down) |

## Things worth knowing (and saying in the viva)

- **Connection window:** at most 64 un-acked reliable messages per channel, never more than 256 ids
  ahead of the oldest un-acked one. An earlier version counted acked-but-not-head messages against
  the window and was 2.5× slower at 30 % loss; the test shows the fixed behaviour.
- **Karn:** every resend uses a fresh sequence number, so acks are unambiguous; RTT samples from
  resends are still skipped and resends back off ×2 up to ×4 (RFC 6298 §5), capped at 1 s.
- **Determinism:** `FixedTrig`'s table was generated offline and is checked by a checksum test;
  `CarSim` uses only `int`/`long`. If `matchesKnownHash` ever fails, something non-deterministic
  crept in — fix it, don't update the constant.
- **Commit–reveal order:** the server publishes `SHA-256(seed)` *before* clients send nonces, so it
  cannot grind seeds against known nonces. Draws use rejection sampling (no modulo bias).
- **Tests use JUnit 5** (`org.junit.jupiter.api.Test`, static `Assertions`).
