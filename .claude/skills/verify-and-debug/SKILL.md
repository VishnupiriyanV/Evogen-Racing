---
name: verify-and-debug
description: How to build, run and debug Mini Party (Gradle commands, running server/clients/bots, reading logs, common libGDX/Gradle/network errors and their fixes). Use when a build, test or run fails, or before declaring a task finished.
---

# Verify and debug

## Build and test
```bash
./gradlew build --console=plain           # everything; must be green
./gradlew :common:test --tests "*AckTracker*"
./gradlew :server:test :netclient:test
```
Test reports: `<module>/build/reports/tests/test/index.html`.

## Run locally (one machine)
```bash
./gradlew :server:run --args="--bots=0 --conditioner=lan"
./gradlew :lwjgl3:run                      # client 1 (repeat in more terminals for more clients)
./gradlew :netclient:runBot --args="127.0.0.1 3"
```
Or press **Host** in the client: it starts an in-process server and connects to it.
Logs: console, plus `logs/server-*.log`, `logs/client-*.csv` when capture (F7) is on.

## Error → fix table
| Error text (contains) | Cause | Fix |
|---|---|---|
| `Unsupported class file major version` | Gradle running on a JDK it does not support | use the wrapper; set `org.gradle.java.home` to JDK 25 in `gradle.properties` |
| `Could not resolve com.badlogicgames.gdx` | no network / wrong version | check `gdxVersion=1.14.2` in `gradle.properties` |
| `No OpenGL context found in the current thread` | GL call off render thread or before `create()` | move the call into `create()`/`render()`; use `postRunnable` |
| `GdxRuntimeException: File not found` | asset path wrong | use the asset services (fallback) and check `docs/06-ASSETS.md` names |
| `restricted method ... System::load` warning (Java 25) | LWJGL native access | harmless; `--enable-native-access=ALL-UNNAMED` is set by the liftoff launcher |
| `BindException: Address already in use` | old server still running | kill it; ports 47000/47001 |
| client stuck on "Connecting…" | firewall / wrong IP / server not running | `docs/08-TESTING.md` §Network diagnosis order |
| reconciliation corrections > 2 px every tick | non-deterministic sim or state quantised before replay | own car must be sent full precision; run `CarSimTest` |
| remote cars jitter | interpolation using arrival time instead of server tick | see `docs/games/30-neon-race.md` §Interpolation |
| everything freezes when a packet is lost | socket read on render thread | network thread + queue |

## Before you say "done"
- `./gradlew build` green.
- No new warnings about unchecked casts in code you wrote.
- `grep -rnE "^[^/*]*\b(float|double)\b" common/src/main/java` prints nothing.
- `grep -rn "com.badlogic" common server netclient` prints nothing.
- You ran the thing (server + client or bots) at least once, unless the card is test-only.
