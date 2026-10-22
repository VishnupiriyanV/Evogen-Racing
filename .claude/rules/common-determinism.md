---
paths:
  - "common/**/*.java"
---
# Rules for `common/`

`common` is compiled into the server, the libGDX client and the bots. Anything here that behaves
differently on two machines breaks client-side prediction (reconciliation drifts) or corrupts packets.

1. **No `float`, `double`, `Float`, `Double`, `Math.sin/cos/sqrt/atan2/pow`** in `common/src/main`.
   Use `evogen.common.math.Fixed` (Q16.16) and `evogen.common.math.FixedTrig`.
   Check before finishing:
   `grep -rnE "^[^/*]*\b(float|double)\b" common/src/main/java` must print nothing.
2. Multiply fixed-point values through `long`: `(int)(((long) a * b) >> 16)`.
3. A simulation step takes its inputs as parameters (state, buttons, frozen flag, track). It must not
   read clocks, random generators, static mutable fields, `HashMap` iteration order, or threads.
4. Never change `FixedTrig`'s table or `CarSim`'s constants without updating the expected-hash test
   on purpose and saying why in `docs/STATUS.md`. A changed hash means every client is now different.
5. Wire codecs: big-endian `ByteBuffer`. Unsigned reads: `get() & 0xFF`, `getShort() & 0xFFFF`,
   `getInt() & 0xFFFFFFFFL` when the value can exceed 2^31. Write with explicit casts `(byte)`,
   `(short)`.
6. `MsgType` codes are explicit constants from `docs/03-PROTOCOL.md`. Never use `ordinal()` on the wire.
7. Every encoder has a matching decoder and a round-trip unit test.
8. Allocation: codecs write into a caller-provided `ByteBuffer`; do not allocate per packet in hot
   paths (snapshot write, input write, header read/write).
