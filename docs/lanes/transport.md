# Lane: transport (E-NET-7, 8, 10, 9, 11, 13, 12)

## Done

- [x] E-NET-7 Congestion control
- [x] E-NET-8 HMAC packet authentication and challenge handshake
- [x] E-NET-10 Fragmentation for large reliable messages
- [x] E-NET-9 Path MTU discovery
- [x] E-NET-11 IPv6

## Log

- 2026-10-24 E-NET-7 — `RateController` (common, integer-only AIMD on a bytes/s budget: +5 %/RTT under 2 % loss, ×0.7 at ≥ 5 % loss or SRTT ≥ 1.5× min and ≥ +20 ms; token bucket of 100 ms; floor one snapshot every 3 ticks; growth capped at 2× offered). `Connection` declares a packet lost when one sent ≥ 3 SEQs later is acked (spurious losses taken back), exposes `packetsLost`, `lossPermille()`, `rate()`; every sent packet drains the bucket. `Session.sendSnapshots` skips a snapshot when `ServerOutbox.allowSnapshot` says no (reliable never skipped); `ServerOutbox.snapshotBudget(id)` = rate/30 bytes per tick for E-NET-2. `ConditionerProfile.limitKbps` + bottleneck (drop-tail, 1 s queue) in `Conditioner`; `--conditioner=lan@48` syntax. Tests: 10 % loss 60.3 kB/s → 20.7 kB/s in 3 RTTs (100 ms); floor → 30 kB/s in 6.9 s; 48 kbps bottleneck queueing delay 1052 ms (off) vs 93 ms (on).
- 2026-10-24 E-NET-8 — `PacketAuth` (javax.crypto HmacSHA256 truncated to 8 B, preallocated Mac/output, constant-time compare; `Cookies` for the stateless challenge: HMAC(secret, ip ‖ port ‖ token ‖ nanoTime/10 s), valid this window and the last). FLAGS bit5 AUTH; `Connection.setAuth` signs every packet and drops untagged/bad ones (`authFailures`); `MAX_PAYLOAD` 1188 → 1180 to always leave room for the tag. New `0x05 CHALLENGE`; JOIN_REQ + cookie[16]; WELCOME + sessionKey[16]; `PROTO_VERSION` 2. `UdpServer.admit` checks token → tag → cookie, else answers CHALLENGE (28 B, no state). `ClientSession` intercepts CHALLENGE and rejoins on a fresh Connection continuing the SEQ space. Dissector shows AUTH and the tag. Tests: every one of 480 flipped bits fails; tampered/untagged packets dropped; a replayed JOIN_REQ from another address (with zero cookie or with the victim's cookie) creates no Connection and does not move the seat (`UdpServerAuthTest`, real loopback sockets); ClientServerIT (both bots + TCP tunnel) green through the handshake. Cost 0.62 µs sign+verify per 210-byte packet; +8 B = 3.8 % of a 16-car snapshot.
- 2026-10-24 E-NET-10 — `Connection.sendReliable` splits bodies > 1178 B into ≤ 255 chunks of 1174 B (FRAG/FRAG_LAST, prefix `group u16, index u8, count u8`, consecutive msgIds); receiver reassembles per channel (ordered: delivered in place; unordered: when complete), at most 128 open groups per channel. Tests: 1000 × 4 KB interleaved with 1000 small on CH_SESSION at 30 % loss all intact and in order (86 s simulated, 4908 resends); 200 × ~3 KB on CH_TURN at 30 % loss each delivered once; 16-player SESSION_START (16-byte names, 255 tracks) = 594 B, one packet; > 299 370 B refused.
- 2026-10-24 E-NET-9 — `Connection` probes PINGs padded to 1200/1400/1472 B (one in flight, 250 ms apart, 1 s timeout, 3 attempts per size), tracks the largest acked probe as per-connection `pmtu` (start 1200), `maxUnreliablePayload()` = pmtu − 20; probe losses excluded from the congestion loss count. `PmtuTest`: a path dropping > 1280 B settles at the acked 1200 probe after 1 + 3 probes, sends nothing over 1200 afterwards, refuses a larger body, 0 congestion losses; a 1472 path reaches 1472 in 3 probes. A 16-car full snapshot (210 B) is one packet at any of these sizes.
- 2026-10-24 E-NET-11 — `UdpServer` opens an INET6 `DatagramChannel` (fallback INET) bound to the wildcard = `::` dual-stack; `TcpLobbyServer` binds `::` (fallback 0.0.0.0). `JoinLink` parses/prints bracketed IPv6 (`evogen://[fd7a::1]:47001`, `[v6]`, bare `fe80::1%eth0`, mixed `v4,[v6]:port`), `isIpv6()`; codes stay IPv4-only. New `ClientServerIT.botsJoinOverIpv6Loopback`: two bots join over `::1` and reach the race in 10.6 s; the IPv4 ITs on the same dual-stack server still pass.

## Decisions

- E-NET-7: the "SRTT rising 50 %" rule also needs SRTT to be ≥ 20 ms above its minimum, otherwise loopback jitter (0.2 → 0.4 ms) counts as congestion and the rate collapses on a LAN.
- E-NET-7: a decision needs ≥ 8 acked-or-lost packets and at least max(SRTT, 50 ms); on a 1 ms LAN "per RTT" would be noise.
- E-NET-7: rate growth stops at 2× the bytes actually offered (RFC 8085 / TFRC idea), so an idle budget does not inflate to the 2 MB/s cap and then take ages to come down.
- E-NET-7: `Conditioner.java` (not on the card) got the bottleneck model, since `limitKbps` needs an implementation. `ServerOutbox` got two default methods (`allowSnapshot`, `snapshotBudget`) and `NetOutbox` implements them; the test `RecordingOutbox` is unchanged.
- E-NET-7: control is always on in the server; the on/off comparison is an in-process experiment (`RateControllerTest.bandwidthLimitedLinkQueueingDelayWithAndWithoutControl`, deterministic simulated clock) rather than a live CLI flag.
- E-NET-8: **protocol version bumped to 2** (`LobbyCodec.PROTO_VERSION`). If another lane also bumps it, the merger keeps one number (3 if both changed HELLO/WELCOME).
- E-NET-8: the tag is on *every* packet of a game Connection from the client's first JOIN_REQ on (the card says "after JOIN_ACK"); this lets the server verify the first JOIN_REQ against the seat key before it creates anything, and avoids a mode switch mid-stream.
- E-NET-8: CHALLENGE is a bare 28-byte datagram outside any Connection (SEQ 0, no tag), intercepted by `ClientSession` before its Connection; after a challenge the client builds a new Connection starting at the old one's next SEQ (`Connection.startAtSeq`), so stale zero-cookie JOIN_REQ copies never poison the new connection's ack window.
- E-NET-8: the session key is generated once per seat (kept across a reconnect with the same token) and carried as two u64 halves in the records so `Welcome`/`JoinReq` stay value-comparable.
- E-NET-8: files beyond the card: `PlayerSlot` (key fields), `SessionTest` (HELLO uses `PROTO_VERSION`, join buffer size), `LobbyCodecTest`/`SessionCodecTest` (new fields), new `server/src/test/.../net/UdpServerAuthTest.java` (the replay test needs the real `UdpServer`), `UdpServer.address(id)` accessor for it.
- E-NET-10: **no 2 s discard of incomplete groups** (docs/03 §9 said so): with it, 3 of 200 3-KB messages on the unordered channel were lost for good at 30 % loss, because their missing chunk was resent > 2 s after the others and the already-received chunks are never resent. Memory is bounded instead by at most 128 open groups per channel (stalest evicted), which an honest sender cannot exceed.
- E-NET-9: `MAX_PACKET` (1200) stays the default and the size for every reliable message and fragment; only unreliable bodies may grow to the discovered pmtu, so a probe result that later turns wrong (route change) can only cost snapshots, never reliable data. No periodic re-probe (RFC 8899 suggests every 10 min); the search runs once per connection.
- E-NET-9: protocol: no new code; a PING may now carry zero padding (receivers already ignored PING bodies).
- E-NET-11: the client side needed no change (`ClientSession` resolves the host with `InetSocketAddress`, and the default `DatagramChannel` on a dual-stack JVM connects to either family), so `ClientSession` was not touched for this card.

## Measurements

- E-NET-7 synthetic (100 ms RTT, 30 kB/s offered, every 10th packet lost): rate 60 337 B/s → 20 694 B/s after 3 RTTs (×0.34); 2 s of loss → floor 1 kB/s; back to 30 kB/s 6.9 s after loss stops.
- E-NET-7 loss estimator: 10 % random wire loss → 313 of 3000 packets declared lost (10.4 %), 0 spurious.
- E-NET-7 bottleneck experiment (262-byte snapshots at 30 Hz = 63 kbps over 48 kbps, 25 ms each way, 1 s drop-tail queue, last 30 s of 60): control **off** — delay avg 1052 ms, p95 1067 ms, 22 snapshots/s delivered, 403 queue drops; control **on** — delay avg 93 ms, p95 232 ms, 14 snapshots/s, 3 queue drops, 985 snapshots skipped at the server, rate settles ≈ 4.5 kB/s. Control trades ⅓ of the snapshots for ten times less latency (the conservative delay trigger leaves some link capacity unused).
- E-NET-8: HMAC-SHA256/64 sign + verify of a 210-byte packet 0.62 µs (JDK 25, this laptop, 200 000 iterations after warm-up); +8 B per packet = 3.8 % of a 16-car full snapshot (210 B), 6.6 % of the 121-byte average delta.
- E-NET-10: 1000 × 4096 B + 1000 small on CH_SESSION, 30 % loss, 5 % dup, 20–60 ms one way: 86.2 s simulated, 4908 resends, 4000 fragments, 1000 reassembled. 16-player SESSION_START 594 B (1 packet).
- E-NET-9: simulated 1472-byte path: pmtu 1472 after 3 probes (≈ 0.8 s after the first ack), max unreliable body 1452 B; 1280-byte path: pmtu 1200 after 4 probes, the 3 × 1400 probes the only drops. 16-car full snapshot 210 B → 1 packet.

## Human checks

- E-NET-8 🧑 Wireshark: load `tools/evogen.lua`, check the Flags tree shows "Auth tag" and the 8-byte "HMAC-SHA256/64 tag" at the end of each packet, and the 0x05 CHALLENGE before the second JOIN_REQ.
- E-NET-9 🧑 Real LAN: two machines, confirm with Wireshark that the 1400/1472-byte PINGs (0x04, mostly zeros) are acked and no IP fragments appear; then a 16-car race still uses one packet per snapshot.
- E-NET-11 🧑 Two machines join over IPv6 link-local or Tailscale IPv6 with a link like `evogen://[fd7a:115c:a1e0::1]:47001` (link-local needs the zone: `[fe80::1%wlan0]`).
