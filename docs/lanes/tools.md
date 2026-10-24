# Lane: tools (E-TOOL-1, 5, 7, 6, 4, 3)

Parallel lane file. The merger copies these lines into `docs/STATUS.md`.

## Done
- [x] E-TOOL-1 Wireshark dissector polish
- [x] E-TOOL-5 Replays from inputs

## Log
- 2026-10-24 E-TOOL-1 — tools/evogen.lua rewritten for protocol v1 (docs/03): every UDP message body decoded (JOIN_REQ/ACK, DISCONNECT, SESSION_START with calendar and PlayerInfo, STANDINGS, PART_START with grid, PART_END with placement/points/best lap, SESSION_END, PLAYER_STATUS, EVENT TRACK/LAP, INPUT_CMD seqs + buttons, SNAPSHOT serverTick/baseline/phase/ticksLeft/lastInput/format, own car, every remote car with its delta mask in both naive and quant formats); expert info + `evogen.retransmit` (link to first frame) for a reliable msgId resent under a new seq; TCP 47001 lobby dissector `evogen_lobby` with reassembly across segments, every lobby frame, and TUNNEL frames decoded as game packets; malformed/short messages flagged instead of throwing; works without the `bit` library (Lua 5.1–5.4). README: install steps and a filter table. No tshark on this machine: verified with a mock of the Wireshark Lua API under lua5.4 and luajit on packets produced by the real Java codecs (11 UDP + lobby + tunnel frames, all decoded field by field).
- 2026-10-24 E-TOOL-5 — ReplayFile (common): header (magic EVR1, version 1, track, part, laps, countdown, quali length, seed, grid) + per-car run-length encoded tick values + the server's classification (placement, finish tick from the start, best lap, final CarState hash). ReplaySim (common, integer only) re-runs it with the same steps as RaceGame (frozen countdown, CarSim, CarCollisions in races only, lap timing, identical ranking with integer sqrt). RaceGame records the value each car was stepped with; Session saves `replays/<yyyyMMdd-HHmmss>-<track>-<part>.evr` at each classification. ReplayScreen: list of the newest 10 replays, playback in RaceScene3D with interpolation, Space play/pause, F ×4, Left/Right scrub 5 s (re-sim from start), Tab next car, C chase/TV, Esc back; REPLAYS button bottom-right of the menu. Tests: RaceReplayTest (server) records 4-car races on Neon Loop and Monza (3 laps, lost inputs) and a qualifying, replays them: every final hash, finish tick, best lap and the placements match; ReplayFileTest (common) round trip, long runs, garbage/truncated files, seek == fresh run, frozen countdown. Live: headless server + 4 runBot bots on UDP 47130 — both saved replays re-simulate to the logged classification. Sizes in Measurements.

## Decisions
- 2026-10-24 — Lobby fields live under a second protocol `evogen_lobby` (Wireshark wants field abbreviations to start with the protocol's filter name); its frames are length u16 + type u8 as in TcpFrames.
- 2026-10-24 — Replay tick value = buttons (bits 0–4) | DRS_ALLOWED (bit 5). The server decides DRS from the gap to the car ahead in doubles; recording its decision keeps ReplaySim integer-only and exact.
- 2026-10-24 — ServerConfig gains `replayDir` (`--replay-dir`, empty = off). `parse` defaults to off so tests write nothing; `ServerMain.main` defaults it to `replays`, and the client's hosted server passes `--replay-dir=<outputPath>/replays` (one line in EvogenGame.hostGame, outside the card list) so the REPLAYS screen finds them.
- 2026-10-24 — Session calls `race.saveReplay()` in enterClassification (one line, outside the card list) because RaceGame cannot know whether the part ends on its own or on the session's time cap.
- 2026-10-24 — The acceptance test lives in a new `server/src/test/.../RaceReplayTest.java` (the recording needs RaceGame, which common tests cannot see); ReplayFileTest covers the file format and the sim.
- 2026-10-24 — Replays store player ids, not names; the replay screen labels cars "CAR n" in team colours.

## Measurements
- 2026-10-24 — E-TOOL-5 replay sizes: 3-lap 4-car race, test autopilot: Neon Loop 1246 ticks 3406 B, Monza 5449 ticks 11 857 B. Real runBot bots over UDP: Neon Loop 3-lap race 1384 ticks 3613 B, 20 s qualifying 750 ticks 2557 B (≈ 2.6 B per tick for 4 cars, vs 4 B raw).

## Human checks
- [ ] 🧑 E-TOOL-5: menu → REPLAYS, open a race, check play/pause, ×4, scrubbing back and forth and Tab between cars look right.
- [ ] 🧑 E-TOOL-1: load `tools/evogen.lua` in Wireshark, capture one weekend on 47000/47001, screenshot a decoded SNAPSHOT and PART_END for the report (no tshark/Wireshark on the agent machine).
