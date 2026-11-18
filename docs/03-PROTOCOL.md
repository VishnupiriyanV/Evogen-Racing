# 03 · Protocol specification — Evogen Racing

All integers are **big-endian**. Notation: `u8 u16 u32` unsigned, `i16 i32` signed two's complement,
`str8` = `u8 length` + that many UTF-8 bytes (max 32 bytes; names max 16), `bytes[n]` raw.
Read unsigned values with masks (`& 0xFF`, `& 0xFFFF`). The reference implementation of everything in
§1–§3 is `docs/reference/common/net/*` and is tested.

## 1. Packet header (12 bytes)

```
byte  0       1       2       3       4   5   6   7   8   9   10  11
     +-------+-------+-------+-------+-------+-------+---------------+
     | PROTO | FLAGS | TYPE  | CHAN  |  SEQ  |  ACK  |   ACK_BITS    |   payload ≤ 1180 B   [tag 8 B]
     +-------+-------+-------+-------+-------+-------+---------------+
PROTO = 0xA7. FLAGS: bit0 RELIABLE, bit1 ORDERED, bit2 FRAG, bit3 FRAG_LAST, bit4 DELTA, bit5 AUTH, bits6-7 0.
SEQ   = this packet's sequence number (u16, wraps).
ACK   = newest SEQ received from the peer (0xFFFF before anything was received).
ACK_BITS bit i = packet (ACK - 1 - i) was also received.  => 33 acks ride on every packet.
```

Datagram cap: **1200 bytes** total (1500 MTU − 20 IP − 8 UDP, with tunnel headroom). The payload
cap is 1180 B (`Connection.MAX_PAYLOAD`) whether or not the AUTH tag is present, so a message fits either way.

**AUTH (E-NET-8).** With FLAGS.AUTH the packet ends with an 8-byte tag: the first 8 bytes of
HMAC-SHA256(sessionKey, header ‖ payload), header byte 1 already including the AUTH bit. `sessionKey`
(16 bytes) comes per seat in WELCOME over TCP. Every packet of a game `Connection` carries it, in both
directions, starting with the client's first JOIN_REQ (stricter than "after JOIN_ACK", and simpler:
the server can check the very first packet before it creates anything). A packet without the flag or
with a wrong tag is dropped and counted (`authFailures`) before its acks are read. Cost measured:
0.62 µs to sign + verify a 210-byte packet; +8 B = 3.8 % of a 16-car full snapshot. The key travels
in clear over TCP, so this stops off-path spoofing and on-path tampering of UDP, not a sniffer that
also reads the TCP lobby; there is no encryption.
One message per packet. If FLAGS.RELIABLE, the payload starts with `msgId u16` (per-channel counter).

## 2. Channels

| Ch | Name | Delivery | Used for |
|---|---|---|---|
| 0 | CONTROL | reliable, ordered | JOIN_REQ, JOIN_ACK, DISCONNECT |
| 1 | SESSION | reliable, ordered | session FSM messages |
| 2 | EVENTS (`CH_TURN` in code) | reliable, unordered | race events: track announcement, lap times |
| 3 | REALTIME | unreliable | INPUT_CMD, SNAPSHOT, heartbeat PING |

## 3. Reliability layer (what `Connection` does)

1. Every outgoing packet takes the next SEQ. The sender stores the last **256** packets in a ring:
   seq, send time (`nanoTime`), channel, msgId (or −1), retransmit flag, tag.
2. Every received SEQ updates `AckTracker`. Every outgoing packet carries `ACK` + `ACK_BITS`.
3. For each acknowledged SEQ found in the ring (and not yet acked): mark acked; if it was **not** a
   retransmission, sample `RTT = now − sentAt` (**Karn's rule**); if it carried a reliable message,
   mark that message delivered; report `(seq, tag)` to the listener (snapshot baseline tracking).
4. `SRTT/RTTVAR/RTO` per **RFC 6298** (α = 1/8, β = 1/4), `RTO = SRTT + max(1 ms, 4·RTTVAR)`,
   clamped to [50 ms, 1000 ms]. Initial SRTT 100 ms.
5. A reliable message not acked after its interval is resent under a **new SEQ** with the **same
   msgId**. Interval = `RTO · 2^min(n−1, 2)` (n = sends so far), capped at 1 s (Karn backoff).
6. Flow control per reliable channel: at most **64** un-acked messages in flight, and never more
   than **256** msgIds ahead of the oldest un-acked one (the receiver's reorder buffer size).
   Acked messages behind an un-acked head do not block the window.
7. Receiver, ordered channels: deliver msgId == `nextExpected`, then drain buffered successors;
   buffer up to 255 ahead; drop older (duplicates).
   Receiver, unordered channel: deliver once; remember seen msgIds (65536-entry table, clearing the
   entry half a cycle ahead to survive wraparound).
8. Unreliable messages are never resent. A newer snapshot supersedes a lost one — that is the whole
   reason not to use TCP, expressed in code.
9. **Heartbeat:** if nothing was sent for 100 ms, or 16 packets arrived since the last send, send an
   empty `PING` (type 0x04, channel 3). Its only job is to carry acks.
10. **Timeout:** no packet received for 5 s → the peer is disconnected.
11. **Loss estimate (E-NET-7):** a sent packet still un-acked when a packet sent 3 or more SEQs later
    has been acked is declared lost (`Connection.packetsLost`); if its ack turns up later it is
    taken back (`spuriousLosses`). No wire change — it is read from ACK/ACK_BITS.
12. **Path MTU discovery (E-NET-9, RFC 8899 simplified):** once the peer has acked anything, each side
    probes with a PING padded with zeros to a whole datagram of 1200, then 1400, then 1472 bytes
    (the receiver ignores a PING's body), one probe in flight, 250 ms apart. An acked probe raises the
    connection's `pmtu` (start 1200) and moves to the next size; 3 probes unacked for 1 s each end the
    search at the last good size. Probe losses are not counted as loss for congestion control.
    Unreliable bodies may use up to `pmtu − 20` bytes (`maxUnreliablePayload()`); reliable messages and
    fragments stay sized for 1200 so a retransmission never depends on the probe result. Java cannot
    set DF portably, so on a real path the kernel decides whether an oversized probe is fragmented
    (Linux sets DF on UDP by default) — on a path that fragments, probes succeed and nothing breaks.
13. **Congestion control (E-NET-7, `RateController`):** an AIMD send-rate budget per connection,
    decided once per max(SRTT, 50 ms) with at least 8 acked-or-lost packets: loss < 2 % → +5 %
    (never past 2× the bytes actually offered), loss ≥ 5 % or SRTT ≥ 1.5 × its minimum (and ≥ 20 ms
    above it) → ×0.7, otherwise hold. Start 32 kB/s, minimum 1 kB/s. Every sent packet drains a token
    bucket (depth 100 ms of rate); the server skips a viewer's SNAPSHOT when the bucket cannot cover it,
    but never more than 2 in a row (floor: one snapshot every 3 ticks). Reliable messages are never
    skipped. Skipping is safe because deltas are only ever encoded against acked ticks (§6).

> Viva note on Karn: because every copy of a message gets a fresh SEQ, an ack is never ambiguous —
> the problem Karn solved for TCP cannot arise here. We still skip RTT samples from retransmissions
> and back off exponentially, exactly as RFC 6298 §5 prescribes, which keeps the estimator
> conservative during loss bursts.

## 4. Connection lifecycle

```
Client                                   Server
  | TCP connect :47001                     |
  |--- HELLO(name, avatar, prevToken) ---->|  assign seat 0..3, token = SecureRandom u32 (≠0)
  |<-- WELCOME(id, token, udpPort) --------|  or REJECT(reason) + close
  |<-- LOBBY_STATE ... (on every change) --|
  | UDP from an ephemeral port             |
  |=== JOIN_REQ(token, id, cookie=0) =====>|  unknown address, valid token + tag, bad cookie
  |<-- CHALLENGE(cookie) ------------------|  stateless: cookie = HMAC(secret, ip ‖ port ‖ token ‖ t/10 s)
  |=== JOIN_REQ(token, id, cookie) =======>|  cookie valid for this address (this or the last window)
  |<== JOIN_ACK(id, serverTick, 30) =======|  -> create Connection for this address, bind to seat
  |<== heartbeats / session messages =====>|
```

- The server **creates a `Connection` for an unknown address only** when the datagram is a
  JOIN_REQ on channel 0 whose token matches a seat (peek: skip 12-byte header + 2-byte msgId, read
  `u32 token, u8 id, cookie[16]`), whose AUTH tag verifies with that seat's key, and whose cookie is
  the one the server would compute for the sender's address. With a bad or zero cookie it answers
  CHALLENGE and stores nothing. Any other datagram from an unknown address is dropped and counted.
  A JOIN_REQ replayed from another address therefore only earns that address a challenge.
- CHALLENGE is a bare datagram, not part of any `Connection`: header with FLAGS 0, type 0x05,
  channel 0, SEQ 0, ACK 0xFFFF, ACK_BITS 0, then the cookie; 28 bytes, smaller than the JOIN_REQ that
  caused it (no amplification), no tag. The client intercepts it before its `Connection`, ignores a
  cookie it already used, and starts a fresh `Connection` whose SEQs continue after the old one's (so
  late copies of the first JOIN_REQ look old) to send JOIN_REQ with the cookie.
- If the seat already has a Connection bound to a different address (client restarted, NAT rebind),
  the old mapping is removed and replaced. Both sides start fresh sequence/msgId counters.
- **IPv6 (E-NET-11):** the server binds `::` dual-stack for both UDP 47000 and TCP 47001 (falling
  back to IPv4 when the host has no IPv6); IPv4 clients keep working unchanged. Links bracket IPv6
  literals (`evogen://[fd7a::1]:47001`, also `v4,[v6]:port`); invite codes stay IPv4-only. The wire
  format does not change — cookies hash the 4- or 16-byte address as the socket reports it.
- **Reconnect:** a client that lost connection reconnects TCP with `HELLO(prevToken)`. If the token
  belongs to a seat, the server answers WELCOME with the same id and `inSession = 1`, then after
  JOIN the session sends the catch-up set (see docs/04 §Reconnection).
- **Leave:** client sends TCP `BYE` and UDP `DISCONNECT(0)` (queue it, pump for up to 200 ms, close).
  During a session the seat stays (marked disconnected); in the lobby the seat is freed.

## 5. Message catalog

### 5.1 UDP messages

| Code | Name | Ch | Dir | Payload |
|---|---|---|---|---|
| 0x01 | JOIN_REQ | 0 | C→S | `token u32, playerId u8, cookie bytes[16]` (all zero on the first try) |
| 0x02 | JOIN_ACK | 0 | S→C | `playerId u8, serverTick u32, tickHz u8` |
| 0x03 | DISCONNECT | 0 | both | `reason u8` (0 quit, 1 timeout, 2 kicked, 3 shutdown) |
| 0x04 | PING | 3 | both | empty — heartbeat, consumed inside `Connection` |
| 0x05 | CHALLENGE | 0 | S→C | `cookie bytes[16]` — bare datagram, see §4 (E-NET-8) |
| 0x10 | SESSION_START | 1 | S→C | `rounds u8, n u8, trackIds u8[n], count u8, PlayerInfo[count]` — the calendar |
| 0x11 | STANDINGS | 1 | S→C | `round u8 (1-based), rounds u8, nextTrackId u8, durationTicks u16, count u8, {id u8, points i16, lastDelta i16}[count]` |
| 0x13 | PART_START | 1 | S→C | `part u8 (1 qualifying, 2 race, 3 sprint), trackId u8, laps u8, countdownTicks u16, durationTicks u16 (qualifying length, 0 for a race), n u8, grid u8[n] [, weather u8]` (player ids, pole first; weather 1 = wet, appended only when wet, E-GAME-5) |
| 0x14 | PART_END | 1 | S→C | `part u8, trackId u8, durationTicks u16, count u8, {id u8, placement u8, points i16, total i16, bestLapTicks u16 (0xFFFF = no lap)}[count]` sorted by placement; race `points` include the +1 fastest-lap bonus |
| 0x15 | SESSION_END | 1 | S→C | `durationTicks u16, count u8, {id u8, total i16, finalPlace u8}[count]` — championship result |
| 0x16 | PLAYER_STATUS | 1 | S→C | `id u8, connected u8` |
| 0x17 | TRACK_DATA | 1 | S→C | custom circuit (E-GAME-6): `trackId u8, name str8, worldW u16, worldH u16, halfWidth u8, laps u8, startX i16, startY i16, n u16, {x i16, y i16}[n], ncp u8, {x i16, y i16}[ncp], ndrs u8, {from u16, to u16}[ndrs]`; ≤ 1102 B (n ≤ 250). Sent before anything names the id (`race-netcode.md` §17) |
| 0x25 | EVENT | 2 | S→C | `part u8, eventCode u8` + body, broadcast. Codes: 1 TRACK `trackId u8, laps u8 [, flags u8]` (flags bit1 wet, E-GAME-5; bit2 paddock start: the start slots are the qualifying garages; bit3 damage rule on, E-GAME-12; bit0 unused since tyres were cut; omitted when 0); 2 LAP `playerId u8, lap u8, lapTicks u16, bestTicks u16`; 5 ELIMINATED `playerId u8, lap u8 (leader's lap, 0 in a reconnect replay), position u8` (`--mode=elimination`; resent to a reconnecting driver for every car already out); 6 SKIP_VOTES `votes u8, needed u8` (qualifying: sent whenever a vote or the set of connected human drivers changes) |
| 0x19 | VOTE_SKIP | 2 | C→S | `part u8, vote u8` (1 vote to end qualifying now, 0 take it back). Counted only from a seated human driver while qualifying runs; the session ends (DONE) when every connected human has voted |
| 0x30 | INPUT_CMD | 3 | C→S | `part u8, count u8 (1..8, default 3: `--input-redundancy`), {inputSeq u16, buttons u8}[count]` newest first |
| 0x31 | SNAPSHOT | 3 | S→C | `part u8, serverTick u32, baselineTick i32 (−1 = full)` + race body (`docs/race/race-netcode.md` §4). Header FLAGS.DELTA set when baselineTick ≥ 0 |
| 0x32 | (reserved) | — | — | SNAPSHOT_ACK is not used: receipt is learned from packet acks (tag = tick) |

Codes 0x12 and 0x20–0x24, 0x26 belonged to Mini Party's other games and are retired; never reuse
them, so an old client talking to a new server fails loudly instead of misreading bytes.

`PlayerInfo` = `id u8, name str8, avatarIdx u8, colorIdx u8, flags u8` (bit0 bot, bit1 connected,
bits 2–3 team 0–3 — protocol 3, E-GAME-9).
`colorIdx` = seat index (0..3) → player colour and shape badge (docs/05 §2).

**The part byte.** Every message on channels 2 and 3 starts with the weekend part it belongs to
(`WeekendPart.code`). The server drops (and counts) inputs whose part is not the one on track, and
clients ignore events and snapshots for another part. A late qualifying packet that arrives after the
race has started is therefore harmless — the same job the game id did when there were five games.

### 5.2 TCP lobby frames (port 47001)

Frame: `length u16` (= 1 + payload length, max 4096) + `type u8` + payload.

| Code | Name | Dir | Payload |
|---|---|---|---|
| 0x50 | HELLO | C→S | `protoVersion u8 (=3), prevToken u32 (0 = new), name str8, avatarIdx u8, flags u8` (bit0 bot, bit1 spectator — protocol 3, E-GAME-11) |
| 0x51 | WELCOME | S→C | `playerId u8, token u32, udpPort u16, tickHz u8, inSession u8, sessionKey bytes[16]` |
| 0x52 | LOBBY_STATE | S→C | `phase u8 (0 lobby, 1 countdown, 2 in session), countdownTicks u16, count u8, {PlayerInfo, ready u8}[count], spectators u8` (protocol 3) |
| 0x53 | SET_READY | C→S | `ready u8` |
| 0x54 | SET_AVATAR | C→S | `avatarIdx u8` |
| 0x55 | REJECT | S→C | `reason str8` — server then closes the socket |
| 0x56 | BYE | C→S | empty |
| 0x57 | SET_TRANSPORT | C→S | `mode u8` (0 UDP, 1 TCP) — F6 toggle |
| 0x18 | SET_TEAM | C→S | `team u8` (0–3), lobby only; anything else is ignored and counted (E-GAME-9) |
| 0x58 | TUNNEL | both | a complete UDP packet (header + payload), used only in TCP mode |

Server REJECT reasons: `"Game full"`, `"Game in progress"`, `"Bad protocol version"`, `"Bad name"`,
`"Spectators full"`.

**Spectators (E-GAME-11).** A HELLO with the spectator flag gets no seat: WELCOME carries a
spectator id 100–107 (`GameConstants.SPECTATOR_ID_BASE`, max 8), at any time, also mid-championship
(then `inSession = 1` and the catch-up of §… follows the JOIN). The spectator receives every
CH_SESSION message, every EVENT and one SNAPSHOT per tick whose own-car block is the current
leader's car and whose remote list holds every car (deltas work as for drivers, acked per viewer).
Anything a spectator sends on channels 2/3 (INPUT_CMD) is dropped and counted. The client
interpolates spectator snapshots with a larger delay (200 ms instead of 100 ms).

### 5.3 LAN discovery (UDP 47002, E-NET-13)

A separate tiny socket, not the game `Connection` (`DiscoveryCodec`, `DiscoveryResponder`,
`LanBrowser`). Datagram = `magic u8 (0xA7), type u8, payload`.

| Code | Name | Dir | Payload |
|---|---|---|---|
| 0x5A | DISCOVER | C→broadcast | `proto u8` (= `LobbyCodec.PROTO_VERSION`; servers ignore other versions) |
| 0x5B | ANNOUNCE | S→C (unicast to the sender) | `tcpPort u16, players u8, maxPlayers u8, phase u8 (LOBBY_STATE phase), hostName str8, trackId u8` (first/next track) |

The client sends DISCOVER to 255.255.255.255, every interface broadcast address and 127.0.0.1
(servers on this machine), collects ANNOUNCEs for 1 s, de-duplicates by `hostName:tcpPort` and
repeats every 3 s while the connect screen is open. Servers answer at most 10 DISCOVERs per second
(ANNOUNCE ≤ 41 B vs DISCOVER 3 B: the cap bounds the amplification a spoofed source could get).
The server binds 47002 with SO_REUSEADDR so several servers on one machine all answer; servers
started on port 0 (tests) do not bind it; `--discovery-port=N` overrides (−1 off). IPv4 only.

### 5.4 Rendezvous and hole punching (UDP + TCP 47010, E-NET-12)

`rendezvous` module (`RendezvousServer`; also `EvogenRacingServer --rendezvous-only[=port]`) on a
machine with a public address. Datagrams = `magic u8 (0xA7), type u8, payload`; addresses are
`family u8 (4|6), addr bytes[4|16], port u16`.

| Code | Name | Where | Payload |
|---|---|---|---|
| 0x59 | RV_REGISTER | host → rv (from the **game** UDP socket, every 20 s) | `room u32` |
| 0x5C | RV_LOOKUP | joiner → rv (from its game UDP socket, every 0.5 s, ≤ 3 s) | `room u32` |
| 0x5D | RV_PEER | rv → host / joiner | `role u8, ticket u32, address`: role 0 = your public address (REGISTER answer), 1 = the host (to the joiner), 2 = the joiner (to the host: the PUNCH notice), 3 = no such room |
| 0x5F | RV_PUNCH | host ↔ joiner | empty (2-byte datagram): opens the sender's NAT towards the peer; receivers drop it |
| 0x5E | RV_RELAY | first TCP frame to rv:47010 | `ticket u32, role u8 (1 joiner, 2 host)` — then rv splices the two sockets |

Flow: the host registers its room; the joiner looks it up and gets the host's public UDP address +
a ticket, while the host gets the joiner's public address; each sends 3 PUNCHes to the other; the
joiner opens TCP to the rendezvous with RELAY(ticket, 1), the host dials out with RELAY(ticket, 2),
and the rendezvous pipes the two: the lobby (HELLO, WELCOME…) is relayed, all game UDP goes direct,
JOIN_REQ to the host's public address with the usual cookie/AUTH handshake. Rooms live 60 s after the
last REGISTER, tickets 15 s. Symmetric NATs (a new mapping per destination) defeat this; use Tailscale.

Online links: `evogen://online/<room7>@<rendezvous>[:47010]`; online invite codes
`ON-XXXXX-XXXXX-RRRRRRR` (rendezvous IPv4 + port, then the room, all Crockford base32). The host starts
with `--rendezvous=host[:port] [--room=ABCDEFG]` and logs its link.

## 6. Snapshots, deltas and acks (generic rules)

- The server sends one SNAPSHOT per tick per connected viewer while a realtime game runs. It is
  written **per viewer** (`RaceGame.writeSnapshotFor`).
- The server sends it with `Connection.sendUnreliable(type, body, tag = serverTick, now)`. When the
  packet is acked, `onPacketAcked(seq, tag)` tells the game "viewer V has tick T" → V's baseline.
- **Delta rule:** if V's newest acked tick is within the last **32** ticks and still in the server's
  history ring (64 ticks), encode against it and put that tick in `baselineTick`; otherwise send a
  full snapshot (`baselineTick = −1`). This also gives the "full snapshot fallback" after a blackout.
- **Priority rule (E-NET-2):** a snapshot may leave cars out. The server records which cars each
  snapshot carried; a delta encodes a car against the baseline only if the baseline snapshot carried
  it, otherwise the car's fields are all present.
- **Client rule:** decode and store *every* received snapshot (ring of 64 by tick), even ones too old
  to render, because the server may use any acked tick as a baseline. If a delta's baseline is not in
  the ring, discard the snapshot and count `undecodable` (should stay 0).

## 7. Network conditioner

Applied inside `UdpServer` and `ClientSession`, on outbound packets before the socket and on
inbound packets after the socket. Each direction independently: drop with probability `loss`;
duplicate with probability `dup`; hold for `oneWayDelay ± uniform(jitter)`; if `reorder` is false,
release time is forced ≥ the previous release time (FIFO).

| Preset | Label shown | oneWayDelay | jitter | loss | dup | reorder |
|---|---|---|---|---|---|---|
| PERFECT | perfect | 0 | 0 | 0 | 0 | no |
| LAN | 50 ms / 1 % | 25 ms | 5 ms | 1 % | 0 | no |
| WIFI | 150 ms / 5 % | 75 ms | 15 ms | 5 % | 0.5 % | no |
| BAD | 250 ms / 10 % + reorder | 125 ms | 40 ms | 10 % | 1 % | yes |

`limitKbps` (default 0 = none; CLI `--conditioner=lan@48`) adds a bottleneck: each packet is
serialised at that rate behind a drop-tail queue holding at most 1 s, before the delay above. It is
there to show queueing delay with congestion control on and off (E-NET-7).

The client applies its preset to both directions, so the RTT increase equals the label. Random
numbers come from a `SplittableRandom` seeded per run (logged) so experiments are reproducible.

## 8. TCP transport mode (F6, head-of-line demo)

When the client sends `SET_TRANSPORT(1)`, both sides stop using UDP for that player and send every
packet (same bytes, same `Connection`) inside TCP `TUNNEL` frames on the lobby socket. The game,
messages and reliability layer are unchanged — only the pipe differs.

Loss cannot be injected into a kernel TCP stream from Java, so the conditioner emulates what TCP
does with a loss: in TCP mode a "dropped" packet is **not** dropped; it and *every later packet in
that direction* are held until `dropTime + max(200 ms, 2·SRTT)` (kernel retransmission + in-order
delivery). This is exactly head-of-line blocking. State this emulation in the report and cross-check
once with `clumsy` on Windows dropping real TCP segments.

## 9. Fragmentation (E-NET-10)

A reliable message larger than `MAX_RELIABLE_BODY` (1178 B) is split by `Connection.sendReliable`
into `count` (2..255) chunks of ≤ 1174 B (`FRAG_CHUNK`), each a reliable message of the same type on
the same channel, on consecutive msgIds, with FLAGS.FRAG (and FRAG_LAST on the last). Each chunk body
starts with `group u16` (the msgId of chunk 0), `index u8`, `count u8`. Largest message 255 × 1174 =
299 370 B. The receiver reassembles by group and hands the listener the whole message once, after its
last chunk. On an ordered channel the chunks arrive in order, so the whole message is delivered in
its place among the others; on the unordered channel the group completes whenever its last missing
chunk arrives.

Half-built groups are bounded by count, not time: at most 128 per channel (an honest sender cannot
have more open, since every group uses ≥ 2 msgIds inside the 256-msgId window); past that the stalest
is evicted (`fragGroupsDropped`). The earlier "discard after 2 s" rule was dropped: under 30 % loss a
chunk can be retransmitted more than 2 s after its siblings, and discarding the group then loses a
reliable message for good (measured: 3 of 200 3-KB messages on CH_TURN).

Measured (`ConnectionTest`): 1000 × 4 KB messages interleaved with 1000 small ones on CH_SESSION at
30 % loss + 5 % duplication, 20–60 ms each way: all intact and in order, 86 s simulated, 4908 resends.
A 16-player SESSION_START with 16-byte names and a 255-track calendar is 594 B, one packet.

## 10. Bandwidth (race, 30 Hz)

Fixed part of every race snapshot: UDP-level header 12 + `part, serverTick, baselineTick` 9 +
race header 6 (phase, ticksLeft, lastProcessedInput, format) + own car (full precision) 17 +
remote count 1 = **45 bytes**, plus 1 since E-NET-5: own-car flags bit3 `OWN_INPUT_BUFFER` announces an
`inputBuffer u8` right after the own flags byte (how many of this driver's inputs wait on the server after
the tick; the client's time dilation steers it to 3). The server always sends it to drivers (46 bytes);
spectator views omit it.

| Snapshot mode | Bytes per remote car (incl. id) | Snapshot total (3 remotes) | Per viewer at 30 Hz |
|---|---|---|---|
| naive (float32 x, y, heading, speed + lap, cp, flags) | 20 | 105 | ≈ 3.2 kB/s |
| quant (int16 x/y, u8 heading, int16 speed, full every tick) | 11 | 78 | ≈ 2.3 kB/s |
| delta (changed fields only, vs acked baseline) | ≈ 7–9 while driving | ≈ 69 | ≈ 2.1 kB/s |

With 16 cars (E-NET-1, 15 remotes per viewer; measured by `RaceGameTest.sixteenCarSnapshotsFitAndDeltaIsSmaller`,
16 autopilot cars on the Neon Loop, acks 3 ticks late):

| Snapshot mode | Snapshot total (15 remotes) | Per viewer at 30 Hz |
|---|---|---|
| naive | 45 + 15 × 20 = 345 B | ≈ 10.4 kB/s |
| quant (full) | 45 + 15 × 11 = **210 B** | ≈ 6.3 kB/s |
| delta | **121 B** average | ≈ 3.6 kB/s |

Since E-NET-8 every packet also carries the 8-byte AUTH tag (+8 B, 3.8 % of the 210-byte full snapshot,
≈ 0.24 kB/s per viewer at 30 Hz).

**Own-car extension** (E-GAME-3, after the remote cars, only when a field is non-zero):
`len u8`, then as many of these fields as `len` covers, in order: `lat i32` (sideways velocity,
Q16.16 px/tick), `damage u8` (percent 0..100, E-GAME-12; written only when non-zero, so `len` is 4 for
an undamaged car and 5 for a damaged one). A car that is not sliding and not damaged sends nothing
extra, so the sizes above hold; a slide costs 5 bytes, a damaged car 6. Readers skip any bytes beyond
the fields they know (`race-netcode.md` §15, §19). Remote-car `flags` bit2 = at least 50 % damaged
(E-GAME-12; bit0 finished, bit1 DRS open), so other drivers can see a damaged car smoke.

With interest management (E-NET-2, `--snapshot-budget`, `--priority`; `docs/race/race-netcode.md` §4)
a snapshot carries only the remotes chosen for that viewer: the two nearest every tick, every car at
least once in 10 ticks, the rest by priority inside the byte budget. Measured numbers are in
`docs/STATUS.md` → Measurements.

Even the naive 16-car snapshot is a third of the 1200-byte datagram, so one packet per tick always
suffices; E-NET-2 (priority with a byte budget) is about bandwidth per viewer, not packet size.
Measure your own numbers (netgraph, CSV) for the report.

## 11. Wireshark

`tools/evogen.lua` is a dissector for the header, message names and the part byte. Copy it to
Wireshark's personal plugins folder (Help → About → Folders → Personal Lua Plugins), restart, and
filter with `evogen` or `evogen.type == 0x31`. Install Npcap with loopback support to capture
two clients on one machine.
