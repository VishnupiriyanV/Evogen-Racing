# 00 · Start here (for you, the human)

This pack turns the Mini Party reference site into something **Claude Code** can build one
small, testable step at a time. You stay the project lead: you set up the machine, download assets,
review each plan the agent proposes, and run the two-machine tests an agent cannot do.

## What is in the pack

```
CLAUDE.md                      project instructions, loaded at the start of every session
.claude/settings.json          permission rules (gradle/git allowed, push and rm -rf denied)
.claude/rules/                 rules that load when Claude touches common/, server/, netclient/, core/
.claude/skills/                /implement-task, add-minigame, verify-and-debug
.claude/agents/                protocol-reviewer (read-only review subagent)
docs/
  00-START-HERE.md             this file
  01-PRD.md                    product requirements (FR-x / NFR-x)
  02-ARCHITECTURE.md           modules, packages, threads, class list
  03-PROTOCOL.md               every byte on the wire
  04-MINIGAME-FRAMEWORK.md     the 5-game plug-in pipeline
  games/10..50-*.md            one spec per minigame
  05-CLIENT-UX.md              screens, layout, palette, animation, overlays
  06-ASSETS.md                 what to download, from where, renamed to what
  07-TASKS.md                  T00..T14 task cards with acceptance criteria
  08-TESTING.md                tests, network diagnosis, experiments, demo script
  STATUS.md                    progress tracker the agent updates
  reference/                   verified Java (29 passing tests) + track preview + tools
```

## Decisions this pack makes that differ from the site

The site's Stack page chose JavaFX and argued against libGDX. You asked for libGDX, so the pack
keeps every argument that mattered and contains the cost:

| Site said | This pack does | Why it is still defensible in the viva |
|---|---|---|
| JavaFX `Canvas` client | libGDX 1.14.2 (LWJGL3) client | Only the `core` + `lwjgl3` modules see libGDX. `common`, `server`, `netclient` stay pure Java, so the server still runs headless and the simulation stays deterministic. No Box2D, no engine physics. |
| "No sprites, no sound" | Sprites, fonts, particles and sound, all optional | You asked for it to look good. Every asset has a generated fallback, so a missing file can never break the demo. |
| Separate client simulation thread | Fixed 30 Hz accumulator inside `render()` + a separate network thread | libGDX forbids GL calls off the render thread; the accumulator still decouples tick rate from frame rate, with one fewer thread to get wrong. Network I/O is still never on the render thread. |
| `SHA-256(seed ‖ nonces)` broadcast at round start | Server commits `SHA-256(seed)` *before* nonces exist | Closes a hole: if the server sees the nonces first it can grind seeds. A good viva point. |
| `SNAPSHOT_ACK` message | Snapshot receipt learned from packet acks | Every packet is already acked 33 times over; a dedicated message is redundant. |
| P4 colour purple, Kenney cars | Neon Race cars drawn procedurally as glowing shapes | Keeps the colour-blind-safe palette exactly; no dependence on asset colours. |

## Timeline (today is Wed 7 Oct; freeze is Wed 28 Oct)

| Dates | Tasks | Milestone |
|---|---|---|
| Wed 7 – Thu 8 | T00 setup, T01 common protocol, T02 conditioner/stats | builds green, 29+ tests |
| Fri 9 – Sat 10 | T03 server core, T04 netclient + bots | 4 bots join, keep alive, time out |
| Sun 11 – Mon 12 | T05 client shell, T06 lobby → board → results flow | you + 3 bots loop with stub games |
| Tue 13 – Wed 14 | T07 Russian Roulette | **first playable**, fairness verified |
| Thu 15 | T08 Gold Rush Lite | Wireshark proof of hidden state |
| Fri 16 – Sun 18 | T09 Neon Race prediction | **MVP: three games** (cut-line review Sun 18) |
| Mon 19 – Tue 20 | T10 interpolation + delta snapshots | smooth at 5 % loss |
| Wed 21 – Thu 22 | T11 polish/audio, T12 diagnostics (TCP toggle, CSV) | demo-ready |
| Fri 23 | T13 games 4–5 skeleton + stubs, T14 packaging | five-game playlist runs |
| Sat 24 – Tue 27 | you: experiments, report, rehearsal | figures done |
| Wed 28 | **code freeze** | |

This is tight. If you slip, cut in this order: TCP toggle (T12 part) → delta encoding (keep
quantised full snapshots) → Gold Rush visuals polish → Gold Rush entirely. Never cut the
conditioner, netgraph or the bots.

## One-time setup (you do this, about 1 hour)

1. **JDK 25** (Temurin). `java -version` must say 25.
2. **Claude Code** installed and signed in (instructions: https://code.claude.com/docs/en/overview).
   Run `claude --version` to check it works.
3. **Copy this pack** into the repo root so that `CLAUDE.md`, `.claude/` and `docs/` sit at the top,
   and make the repo a git repository (`git init`) — the reviewer subagent reads `git diff`.
4. **Generate the libGDX project with gdx-liftoff** (task T00 lists the exact choices; it is a GUI,
   so you click it, the agent does not).
5. **Download assets** listed in `docs/06-ASSETS.md` (about 20 minutes; all free, mostly CC0).
   Optional: the game runs without them.
6. **Firewall rules** (elevated prompt, both machines):
   ```
   netsh advfirewall firewall add rule name="MiniParty UDP" dir=in action=allow protocol=UDP localport=47000 profile=any
   netsh advfirewall firewall add rule name="MiniParty TCP" dir=in action=allow protocol=TCP localport=47001 profile=any
   ```

## How to drive Claude Code

Open a terminal in the repo root and run `claude`. Check the setup once with `/context` (CLAUDE.md
should be listed under memory files) and `/skills` or `/` autocomplete (`/implement-task` should appear).

For **each task card**:

1. `/clear` (fresh context — the docs carry the state, not the chat history).
2. Switch to **plan mode** (Shift+Tab until the mode indicator says plan) so Claude can read but not edit.
3. Type `/implement-task T03` (change the id; with no id it picks the next unticked task).
4. **Review the plan.** Reject it if it touches files the card does not list, invents features, or
   skips tests. Ask it to re-plan.
5. Approve and leave plan mode. Claude implements, runs Gradle, runs the `protocol-reviewer`
   subagent on its own diff, and updates `docs/STATUS.md`.
6. **Check the 🧑 items yourself** (anything visual or multi-machine).
7. Let it commit with the suggested message (it asks first); tag where the card says so. You push.

Tips for a smaller/cheaper model (`/model` to switch): the reference code and task cards are written
so a smaller model can follow them. Use a stronger model for planning T03, T09 and T10 if you have
one, then switch down for implementation. If Claude loops on the same error three times, press Esc,
`/clear`, paste the error and say "use the verify-and-debug skill". Long-running commands (server,
client) are best started by you in a separate terminal.

If you already have working code from the earlier weeks (the site expected the transport finished by
27 Sep), tell Claude in T00. Default advice: **adopt `docs/reference/` as-is** — it is tested and
the rest of the docs assume its API. Keep your own transport only if its tests pass *and* you update
`docs/03-PROTOCOL.md` to match it.

## What you must do personally

- Two-machine test of every milestone (the agent cannot).
- Wireshark captures for the report (T08, T12).
- Run the five experiments and write the report (Week of 24 Oct).
- Rehearse the demo twice on the real lab hardware with your own switch or hotspot.
- Keep `LOG.md` (your own diary, separate from `docs/STATUS.md`).
