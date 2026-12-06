# bw-test-mcp — Headless StarCraft Test Runner & Replay/CherryVis Analyzer for Ecgberht

Local MCP server (Python + FastMCP via `uv`) to launch automated headless StarCraft: Brood War scenarios using **`bwheadless`** (no GUI, supports LF3 latency forks), collect **CherryVis `trace.json`** and **`.rep` replays**, and automatically diagnose bugs (command spam, production stalls, supply blocks, squad oscillation, Java exceptions).

## Configuration

Paths can be configured via **environment variables**, **`local_config.json`** (copied from `local_config.example.json` or set via the `configure_environment` MCP tool), or **per-tool arguments**:

| Setting | Env Variable | Notes |
|---|---|---|
| StarCraft 1.16.1 folder | `STARCRAFT_DIR` (or `BW_STARCRAFT_DIR`) | Must contain `StarCraft.exe` and `bwapi-data/bwapi.ini` |
| `bwheadless` binary | `BWHEADLESS_EXE` | Auto-detected in `STARCRAFT_DIR` (`bwheadless.exe` / `bwheadless-lf3.exe`) |
| `BWAPI.dll` | `BWAPI_DLL` | Auto-detected at `STARCRAFT_DIR/bwapi-data/BWAPI.dll` |
| `screp` replay parser | `SCREP_EXE` | Optional (`icza/screp` single binary); auto-detected on `PATH` |
| Java JDK | `ECGBERHT_JAVA_HOME` / `JAVA_HOME` | Auto-discovered via `mise where java` (same JDK used for Ecgberht) |
| Extra `bwheadless` args | `BWHEADLESS_EXTRA_ARGS` | Optional space-separated flags |

## MCP Tools
- `check_environment` — validates all local binaries, `mise` JDK, `bwapi.ini`, `Ecgberht.jar`, and detected maps.
- `configure_environment` — saves paths into `local_config.json`.
- `list_scenarios` — lists predefined scenarios from `scenarios.json` + maps in `STARCRAFT_DIR/maps`.
- `run_scenario` — builds `Ecgberht.jar` (optional), patches `bwapi.ini` & `config.json` with guaranteed restore, runs `bwheadless` + Ecgberht, and returns instant anomaly diagnostics.
- `list_runs` — lists past test runs stored in `runs/`.
- `analyze_run` — full diagnostic report combining `bot.log`, CherryVis `trace.json`, and `replay.rep`.
- `query_cherryvis` — targeted frame-range and log queries on any CherryVis `trace.json`.
- `analyze_replay` — parses any `.rep` replay with `screp` (APM/EAPM, build order, command spam detection, frame window inspection).

## Running Tests
```powershell
uv --directory tools/bw-test-mcp run --extra dev pytest
```
