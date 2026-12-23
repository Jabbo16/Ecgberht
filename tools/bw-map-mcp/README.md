# bw-map-mcp — Standalone StarCraft: Brood War 1.16.1 Map Editor & Regression Scenario Builder MCP

Standalone Python MCP server (`FastMCP` / `uv` / `ruff` / `pytest`) with a **pure-Python StarCraft: Brood War 1.16.1 map engine** (legacy MPQ v1 + lossless `scenario.chk` with canonical 1040-byte `VCOD`, `VER=205`, classic `STR `).

Designed to version Ecgberht test scenarios as human-readable JSON specs in Git (`specs/*.json`), compile them deterministically to 1.16.1 `.scx` maps, sync managed entries into [`tools/bw-test-mcp/scenarios.json`](../bw-test-mcp/scenarios.json), and validate bot regressions via `pytest -m e2e`.

## Key Capabilities

- **Zero native dependencies:** Pure-Python MPQ v1 writer (sectors stored without compression) and MPQ v1 reader (uncompressed, zlib, and PKWARE DCL explode for cloning existing `.scx`/`.scm` maps).
- **Strict 1.16.1 compatibility:** Emits `VER=205`, `TYPE=RAWB`, canonical `VCOD`, `STR ` (never Remastered-only `STRx`), `MTXM` + `TILE`, `PUPx`, `PTEx`, `MRGN`, `UNIT`, `FORC`, and `TRIG`.
- **Git-versioned declarative specs (`specs/*.json`):** Each spec bundles `map` (terrain/presets/units/upgrades/triggers), `scenario` (execution config for `bw-test-mcp`), and `assertions` (automated E2E regression checks, such as `buildings` in a map region, `forbidden_losses` and `expected_end_strat`).
- **Visual inspection without launching a GUI:** Built-in zero-dependency **SVG preview renderer** + inline **ASCII minimap**, plus an optional `open_map_in_editor` bridge for SCMDraft 2 / Chkdraft / scmJS.

## MCP Tools (17)

- **Environment & Discovery:** `check_map_environment`, `configure_map_environment`, `list_map_catalog`, `list_scenario_specs`
- **Declarative Specs & E2E Sync:** `create_scenario_spec`, `build_scenario_suite`, `evaluate_regression_run`, `run_openbw_regression`
- **Direct `.scx` Inspection & Lossless Editing:** `inspect_map`, `clone_and_edit_map`, `edit_map_terrain`, `edit_map_units`, `edit_map_upgrades_tech`, `edit_map_triggers`
- **Validation, Previews & Optional GUI Bridge:** `validate_map`, `render_map_preview`, `open_map_in_editor`

## Quick Start (`uv`)

```bash
cd tools/bw-map-mcp
uv sync --extra dev

# Run unit & contract tests (no StarCraft installation required)
uv run pytest -m "not e2e" -v

# Lint and format check
uv run ruff check src tests
uv run ruff format --check src tests

# Compile all Git-versioned specs to dist/ (and sync to STARCRAFT_DIR + bw-test-mcp/scenarios.json)
uv run bw-map-mcp build-all

# Run live E2E regression tests against StarCraft 1.16.1 + bw-test-mcp (or OpenBW)
uv run pytest -m e2e -v

# Explicitly select the OpenBW headless backend (requires OPENBW_DIR with StarDat/BrooDat/Patch_rt MPQs + the BWAPI4J bridge)
BW_E2E_BACKEND=openbw OPENBW_DIR=/path/to/openbw uv run pytest -m e2e -v
```

## Optional OpenBW Backend Notes

Generated `.scx` files (MPQ v1 + `VER=205` + `STR `) are directly loadable by **OpenBW**.
- Prerequisites:
  - Build `Ecgberht.jar` (`sh gradlew fatJar`). Note that Ecgberht's `BWAPI4J` reads `-Dbwapi4j.bridgeType=OPENBW` and loads `libOpenBWAPI4JBridge.so` (Linux) / `OpenBWAPI4JBridge.dll` (Windows) from `-Djava.library.path`.
  - Place `StarDat.mpq`, `BrooDat.mpq`, `Patch_rt.mpq`, and the libraries that BWAPI4J builds with `OPENBW=1` (`libOpenBWAPI4JBridge.so`, `libOpenBWData.so`, `libBWAPI.so` and `libBWAPILIB.so`) inside `OPENBW_DIR`. The game runs inside the Java process of the bot, so `BWAPILauncher` is not needed.
  - On Linux, also copy `libzstd-jni.so` from the Linux `zstd-jni` jar into `OPENBW_DIR`. `Ecgberht.jar` only includes the Windows one, and the trace needs it.
  - Before you build BWAPI4J, run `git apply` in its folder with `tools/bw-map-mcp/openbw/report-victory.patch`. Without it, OpenBW reports every victory as a loss.
- Results are stored in `tools/bw-test-mcp/runs`, like the other test runs.
- Configure `openbw_dir` and `openbw_bridge_lib` (all strictly confined inside `openbw_dir`) via `configure_map_environment` or env vars (`OPENBW_DIR`, `OPENBW_BRIDGE_LIB`).
- `validate_map` includes an `openbw_compatibility` report indicating whether a scenario runs natively (`native`) or uses triggers that OpenBW does not support, such as `RunAiScript` and `SetAlliance` (`with_caveats`). Computer players without orders stay idle on OpenBW, because it has no Blizzard AI.
- OpenBW counts the elapsed time of the triggers in frames, so the sync to OpenBW multiplies it by 15. Write the specs with StarCraft seconds.
- OpenBW always returns `false` for `isUnderAttack()` and ignores the lifted state of buildings, so scenarios that need them only work on StarCraft.

## MCP Client Configuration

```json
{
  "mcpServers": {
    "bw-map-mcp": {
      "command": "uv",
      "args": ["run", "--directory", "tools/bw-map-mcp", "bw-map-mcp"]
    }
  }
}
```
