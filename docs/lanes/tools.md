# Lane: tools (E-TOOL-1, 5, 7, 6, 4, 3)

Parallel lane file. The merger copies these lines into `docs/STATUS.md`.

## Done
- [x] E-TOOL-1 Wireshark dissector polish

## Log
- 2026-10-24 E-TOOL-1 — tools/evogen.lua rewritten for protocol v1 (docs/03): every UDP message body decoded (JOIN_REQ/ACK, DISCONNECT, SESSION_START with calendar and PlayerInfo, STANDINGS, PART_START with grid, PART_END with placement/points/best lap, SESSION_END, PLAYER_STATUS, EVENT TRACK/LAP, INPUT_CMD seqs + buttons, SNAPSHOT serverTick/baseline/phase/ticksLeft/lastInput/format, own car, every remote car with its delta mask in both naive and quant formats); expert info + `evogen.retransmit` (link to first frame) for a reliable msgId resent under a new seq; TCP 47001 lobby dissector `evogen_lobby` with reassembly across segments, every lobby frame, and TUNNEL frames decoded as game packets; malformed/short messages flagged instead of throwing; works without the `bit` library (Lua 5.1–5.4). README: install steps and a filter table. No tshark on this machine: verified with a mock of the Wireshark Lua API under lua5.4 and luajit on packets produced by the real Java codecs (11 UDP + lobby + tunnel frames, all decoded field by field).

## Decisions
- 2026-10-24 — Lobby fields live under a second protocol `evogen_lobby` (Wireshark wants field abbreviations to start with the protocol's filter name); its frames are length u16 + type u8 as in TcpFrames.

## Measurements

## Human checks
- [ ] 🧑 E-TOOL-1: load `tools/evogen.lua` in Wireshark, capture one weekend on 47000/47001, screenshot a decoded SNAPSHOT and PART_END for the report (no tshark/Wireshark on the agent machine).
