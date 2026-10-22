# 00 · Start here (for you, the human)

**Evogen Racing** is a 2–4 driver LAN racing game in Java. Drivers race a championship over a
calendar of tracks; every track is a race weekend of qualifying and a race. The real deliverable is
still the **hand-written reliable-UDP protocol** underneath: client prediction, reconciliation,
interpolation, per-viewer delta snapshots, all measurable live.

The project started as *Mini Party* (five minigames). Phase 1 built that and shipped it. On
2026-10-22, on the `evogen-racing` branch, it was cut down to the racing game only, because the race
exercises the protocol more than any other game. The other four games, their specs and their assets
are gone. `main` still holds Mini Party.

## The document map

```
CLAUDE.md                      project instructions, loaded at the start of every session
.claude/rules/                 rules that load when Claude touches common/, server/, netclient/, core/
.claude/skills/                /implement-task, add-race-feature, verify-and-debug
.claude/agents/                protocol-reviewer (read-only review subagent)
docs/
  00-START-HERE.md             this file
  01-PRD.md                    product requirements (FR-x / NFR-x) and the Phase 2 scope
  02-ARCHITECTURE.md           modules, packages, threads, class list, session FSM, CLI options
  03-PROTOCOL.md               every byte on the wire
  04-RACE-WEEKEND.md           championship, qualifying, race, points, reconnection
  race/race-netcode.md         the car on track: sim, input buffer, prediction, interpolation, delta
  05-CLIENT-UX.md              screens, layout, palette, animation, overlays
  06-ASSETS.md                 every asset, its source and licence
  07-TASKS.md                  Phase 1 history (T00–T14, E00) + Phase 2 task cards (E-*)
  08-TESTING.md                tests, network diagnosis, experiments, demo script
  STATUS.md                    progress tracker the agent updates
  reference/                   verified Java (the transport and the car sim) + tools
```

What replaced what:

| Mini Party | Evogen Racing |
|---|---|
| `docs/games/10..50-*.md` | `docs/race/race-netcode.md` (the old Neon Race spec, kept and updated) |
| `docs/04-MINIGAME-FRAMEWORK.md` | `docs/04-RACE-WEEKEND.md` |
| board → intro → minigame → results | standings → qualifying → grid → race → classification |
| 5/3/1 points per minigame | F1 points 25/18/15/12/10/8/6/4/2/1 per race |
| `party.*` packages, `MiniPartyGame` | `evogen.*` packages, `EvogenGame` |

## One-time setup (about 30 minutes)

1. **JDK 25** (Temurin). `java -version` must say 25. The repo pins it in `mise.toml`.
2. **Claude Code** installed and signed in. `claude --version` checks it.
3. **Firewall rules** on every Windows machine that hosts (elevated prompt):
   ```
   netsh advfirewall firewall add rule name="Evogen UDP" dir=in action=allow protocol=UDP localport=47000 profile=any
   netsh advfirewall firewall add rule name="Evogen TCP" dir=in action=allow protocol=TCP localport=47001 profile=any
   ```
   On Linux with ufw: `sudo ufw allow 47000/udp && sudo ufw allow 47001/tcp`.
4. Check the build: `./gradlew build` must be green.
5. Assets are in the repo already (CC0/OFL, see `assets/CREDITS.md`). The game also runs with an
   empty `assets/` folder.

## How to drive Claude Code

Open a terminal in the repo root and run `claude`. For **each task card** in `docs/07-TASKS.md`:

1. `/clear` (fresh context; the docs carry the state, not the chat history).
2. Switch to **plan mode** (Shift+Tab) so Claude can read but not edit.
3. Type `/implement-task E-NET-2` (any card id; with no id it picks the first unticked one in
   `docs/STATUS.md`).
4. **Review the plan.** Reject it if it touches files the card does not list, invents features or
   skips tests.
5. Approve and leave plan mode. Claude implements, runs Gradle, runs the `protocol-reviewer`
   subagent on its diff and updates `docs/STATUS.md`.
6. Check the 🧑 items yourself (anything visual or multi-machine).
7. Commit with the suggested message (or let Claude commit if you said so). You push.

Use a stronger model for planning the cards marked *hard* (E-NET-1, E-NET-5, E-NET-9, E-PLAT-2).
If Claude loops on the same error three times, press Esc, `/clear`, paste the error and say "use
the verify-and-debug skill". Long-running commands (server, client) are best started by you in a
separate terminal.

## Phase 2 roadmap

The Phase 2 cards in `docs/07-TASKS.md` come in four groups. Do them roughly in this order; each card
says what it depends on.

| Group | Cards | What it adds |
|---|---|---|
| Networking | `E-NET-*` | redundant inputs, adaptive interpolation delay, 8–16 cars with priority snapshots, server input buffer + client time dilation, contact prediction, congestion control, packet authentication, LAN discovery, MTU discovery, IPv6, NAT hole punching |
| Game modes | `E-GAME-*` | fastest-lap point, slipstream, handling model, tyres and pit stops, elimination, team racing, kart items, replays and ghost time trial, track editor, weather |
| Tooling | `E-TOOL-*` | automated experiments with graphs, bot soak test, live web dashboard, spectators, browser viewer, Wireshark dissector checks |
| Platform | `E-PLAT-*` | gamepad, split-screen, Android |

The networking group is the one the report is marked on. If time is short, do E-NET-1, E-NET-2,
E-NET-3, E-NET-7 and E-TOOL-1 first: they produce the numbers for the report.

## What you must do personally

- Two-machine test of every networking card (the agent cannot).
- Wireshark captures for the report (use `tools/evogen.lua`).
- Run the experiments (`docs/08-TESTING.md`) and write the report.
- Rehearse the demo on the real lab hardware with your own switch or phone hotspot. Campus Wi-Fi
  often isolates clients; Tailscale works around it.
- Keep your own diary (`LOG.md`), separate from `docs/STATUS.md`.
