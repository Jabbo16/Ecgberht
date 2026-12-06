# bw-test-mcp — Headless StarCraft Test Runner, SSCAIT/BASIL Integration & CherryVis/Replay Analyzer

Local MCP server (Python + FastMCP via `uv`) to launch automated StarCraft: Brood War test scenarios for **Ecgberht** using **`bwheadless_lf3.exe`**, download opponent bots from **SSCAIT** (supporting DLL `AI_MODULE`, `EXE`, `JAVA_JNI` / `JAVA_MIRROR` bots across BWAPI 4.1.2 / 4.2.0 / 4.4.0), fetch and analyze recent **BASIL ladder** replays & crash logs, and diagnose bugs automatically from **CherryVis `trace.json`** and **`.rep` replays (`screp`)**.

## Configuration

Paths can be configured via **environment variables**, **`local_config.json`** (copied from `local_config.example.json` or set via `configure_environment`), or **per-tool arguments**:

| Setting | Env Variable | Notes |
|---|---|---|
| StarCraft 1.16.1 folder | `STARCRAFT_DIR` (or `BW_STARCRAFT_DIR`) | Must contain `StarCraft.exe` and `bwapi-data/bwapi.ini` |
| `bwheadless` binary | `BWHEADLESS_EXE` | Auto-detected (`bin/bwheadless_lf3.exe` preferred, then `bwheadless.exe`) |
| `BWAPI.dll` | `BWAPI_DLL` | Auto-detected at `STARCRAFT_DIR/bwapi-data/BWAPI.dll` |
| `screp` replay parser | `SCREP_EXE` | Auto-detected in `bin/screp.exe` or `PATH` |
| Java JDK | `ECGBERHT_JAVA_HOME` / `JAVA_HOME` | Auto-discovered via `mise where java` (32-bit Temurin 8 for BWAPI4J) |
| SSCAIT API mirror | `SSCAIT_API_URL` | Defaults to `https://sscaitournament.com/api/bots.php` with local cache fallback |
| Extra `bwheadless` args | `BWHEADLESS_EXTRA_ARGS` | Optional space-separated flags |

## Scenarios (`scenarios.json`)
- **Full 1v1 vs Blizzard AI (all 3 races, `SINGLE_PLAYER`):** `melee_vs_zerg`, `melee_vs_protoss`, `melee_vs_terran`
- **Headless LF3 Ecgberht Mirrors (`MULTIPLAYER`):** `melee_vs_terran_mech`, `mirror_tvt_bio`, `mirror_tvt_wraith`, `mirror_island_empire`, `mirror_plasma_wraith_hell`
- **Headless LF3 1v1 vs SSCAIT / Local Bots:** `bot_vs_zerg_bot`, `bot_vs_protoss_bot`, `bot_vs_terran_bot` (pass `opponent_bot="<name>"`)
- **UMS Micro / Defense / Macro Maps (`USE_MAP_SETTINGS`):** `ums_marines_5v5`, `ums_dragoons_zealots`, `ums_12_marines_vs_base`, `ums_6_zerglings_vs_base`, `ums_eco_terran_bench`, `ums_highground_ramp`, `ums_elevated_middle`, `ums_choke_4wt`

### Opponent Bot Types & BWAPI Version Isolation
When running an external opponent (`opponent_bot` or `opponent_dll`), Player 2 gets an isolated `--installpath` (`runs/<run_id>/opp_install/bwapi-data/`) and its own `-l <opp_BWAPI.dll>`:
- **`AI_MODULE` (`.dll`) bots** run in-process inside Player 2's `StarCraft.exe`, so **any BWAPI version** (4.1.2, 4.2.0, 4.4.0) runs cleanly alongside Ecgberht's BWAPI 4.2.0.
- **`JAVA_JNI` / `JAVA_MIRROR` (`.jar`) and `EXE` client bots** are launched as separate client processes (using `run_proxy.bat` if bundled, or `java -jar` / `.exe`). Note that external clients share Windows BWAPI shared-memory (`GameTable`), so matching BWAPI 4.2.0 is recommended for client-vs-client matches.

## MCP Tools (15)
- **Environment & Execution:** `check_environment`, `configure_environment`, `list_scenarios`, `run_scenario`, `list_runs`
- **Local Diagnostics:** `analyze_run`, `query_cherryvis`, `analyze_replay`
- **SSCAIT & Local Opponents:** `list_sscait_bots`, `download_sscait_bot`, `list_local_bots`, `install_local_bot`
- **BASIL Ladder Analysis:** `list_basil_games`, `download_basil_replays`, `analyze_basil_games`

## Running Tests & Linting
```powershell
tools\bw-test-mcp\.venv\Scripts\ruff.exe check tools\bw-test-mcp\src tools\bw-test-mcp\tests
tools\bw-test-mcp\.venv\Scripts\ruff.exe format --check tools\bw-test-mcp\src tools\bw-test-mcp\tests
tools\bw-test-mcp\.venv\Scripts\pytest.exe tools\bw-test-mcp\tests -v
```
