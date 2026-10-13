---
paths:
  - "common/**/*.java"
  - "server/**/*.java"
  - "netclient/**/*.java"
---
# Java protocol traps — check your code against each line

| Trap | Symptom | Fix |
|---|---|---|
| Signed bytes | length 200 reads as -56 | `int v = buf.get() & 0xFF;` |
| No unsigned short | seq 40000 becomes negative, comparisons invert | hold as `int`, `& 0xFFFF` on read |
| Forgot `flip()` | zero bytes sent | write → `flip()` → send; or use absolute puts |
| Reused buffer | stale tail bytes resent | `clear()` before writing each packet |
| `x << 32` | Java shifts by `32 % 32 = 0`, value unchanged | special-case shifts of 32+ (see `AckTracker`) |
| `>>` vs `>>>` on bitfields | high bit smears | use `>>>` for unsigned bit fields |
| `currentTimeMillis()` | negative RTT samples, jumps | `System.nanoTime()` |
| socket on render thread | whole client freezes, looks like packet loss | network thread + queue |
| allocating per packet | GC pauses appear as jitter in graphs | preallocated direct buffers, reuse objects |
| `float` in simulation | reconciliation drifts a fraction of a pixel per tick | fixed point in `common` |
| localhost-only testing | no loss, no reorder, bugs invisible | conditioner on by default (60 ms / 2 %) |
| Windows `Thread.sleep(1)` ≈ 15 ms | 30 Hz loop runs at ~21 Hz | `parkNanos` then spin for last 2 ms |
| Public-profile firewall | server never sees a datagram | `netsh` rules with `profile=any` (see docs/08) |
