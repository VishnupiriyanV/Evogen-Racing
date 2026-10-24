# Lane: transport (E-NET-7, 8, 10, 9, 11, 13, 12)

## Done

- [x] E-NET-7 Congestion control

## Log

- 2026-10-24 E-NET-7 — `RateController` (common, integer-only AIMD on a bytes/s budget: +5 %/RTT under 2 % loss, ×0.7 at ≥ 5 % loss or SRTT ≥ 1.5× min and ≥ +20 ms; token bucket of 100 ms; floor one snapshot every 3 ticks; growth capped at 2× offered). `Connection` declares a packet lost when one sent ≥ 3 SEQs later is acked (spurious losses taken back), exposes `packetsLost`, `lossPermille()`, `rate()`; every sent packet drains the bucket. `Session.sendSnapshots` skips a snapshot when `ServerOutbox.allowSnapshot` says no (reliable never skipped); `ServerOutbox.snapshotBudget(id)` = rate/30 bytes per tick for E-NET-2. `ConditionerProfile.limitKbps` + bottleneck (drop-tail, 1 s queue) in `Conditioner`; `--conditioner=lan@48` syntax. Tests: 10 % loss 60.3 kB/s → 20.7 kB/s in 3 RTTs (100 ms); floor → 30 kB/s in 6.9 s; 48 kbps bottleneck queueing delay 1052 ms (off) vs 93 ms (on).

## Decisions

- E-NET-7: the "SRTT rising 50 %" rule also needs SRTT to be ≥ 20 ms above its minimum, otherwise loopback jitter (0.2 → 0.4 ms) counts as congestion and the rate collapses on a LAN.
- E-NET-7: a decision needs ≥ 8 acked-or-lost packets and at least max(SRTT, 50 ms); on a 1 ms LAN "per RTT" would be noise.
- E-NET-7: rate growth stops at 2× the bytes actually offered (RFC 8085 / TFRC idea), so an idle budget does not inflate to the 2 MB/s cap and then take ages to come down.
- E-NET-7: `Conditioner.java` (not on the card) got the bottleneck model, since `limitKbps` needs an implementation. `ServerOutbox` got two default methods (`allowSnapshot`, `snapshotBudget`) and `NetOutbox` implements them; the test `RecordingOutbox` is unchanged.
- E-NET-7: control is always on in the server; the on/off comparison is an in-process experiment (`RateControllerTest.bandwidthLimitedLinkQueueingDelayWithAndWithoutControl`, deterministic simulated clock) rather than a live CLI flag.

## Measurements

- E-NET-7 synthetic (100 ms RTT, 30 kB/s offered, every 10th packet lost): rate 60 337 B/s → 20 694 B/s after 3 RTTs (×0.34); 2 s of loss → floor 1 kB/s; back to 30 kB/s 6.9 s after loss stops.
- E-NET-7 loss estimator: 10 % random wire loss → 313 of 3000 packets declared lost (10.4 %), 0 spurious.
- E-NET-7 bottleneck experiment (262-byte snapshots at 30 Hz = 63 kbps over 48 kbps, 25 ms each way, 1 s drop-tail queue, last 30 s of 60): control **off** — delay avg 1052 ms, p95 1067 ms, 22 snapshots/s delivered, 403 queue drops; control **on** — delay avg 93 ms, p95 232 ms, 14 snapshots/s, 3 queue drops, 985 snapshots skipped at the server, rate settles ≈ 4.5 kB/s. Control trades ⅓ of the snapshots for ten times less latency (the conservative delay trigger leaves some link capacity unused).

## Human checks

- (none for E-NET-7)
