from __future__ import annotations

import sys
from pathlib import Path

import pytest

from bw_map_mcp.config import DEFAULT_REPO_ROOT, resolve_map_config
from bw_map_mcp.regression import evaluate_regression_assertions
from bw_map_mcp.spec_compiler import build_scenario_suite, load_spec_file

BW_TEST_MCP_SRC = DEFAULT_REPO_ROOT / "tools" / "bw-test-mcp" / "src"


def _spec_files() -> list[Path]:
    cfg = resolve_map_config()
    if not cfg.specs_dir.exists():
        return []
    return sorted(cfg.specs_dir.glob("*.json"))


@pytest.mark.e2e
@pytest.mark.parametrize("spec_path", _spec_files(), ids=lambda p: p.stem)
def test_e2e_bot_regression_scenario(spec_path: Path) -> None:
    """
    Opt-in end-to-end regression suite (`pytest -m e2e`).
    Compiles each Git-versioned spec in `specs/*.json` to a 1.16.1 `.scx`, syncs it to
    STARCRAFT_DIR and `tools/bw-test-mcp/scenarios.json`, executes Ecgberht via `bw-test-mcp`,
    and verifies the spec's regression assertions (zero exceptions, win condition, no anomalies).
    """
    map_cfg = resolve_map_config()
    if not map_cfg.starcraft_dir or not map_cfg.starcraft_dir.exists():
        pytest.skip("STARCRAFT_DIR not configured/available locally; skipping live StarCraft 1.16.1 E2E test.")

    if str(BW_TEST_MCP_SRC) not in sys.path:
        sys.path.insert(0, str(BW_TEST_MCP_SRC))

    from bw_test_mcp.config import resolve_config
    from bw_test_mcp.runner import run_headless_scenario

    test_cfg = resolve_config(starcraft_dir=str(map_cfg.starcraft_dir))
    bwh = test_cfg.resolved_bwheadless_exe
    if not bwh or not bwh.exists():
        pytest.skip("bwheadless executable not found locally; skipping live StarCraft 1.16.1 E2E test.")

    spec = load_spec_file(spec_path)
    scenario_name = str(spec.get("scenario_name") or spec_path.stem)

    # 1. Deterministically compile & sync map + scenarios.json entry
    build_scenario_suite(
        map_cfg,
        names=[scenario_name],
        sync_to_starcraft=True,
        sync_scenarios_json=True,
        render_preview=False,
    )

    # 2. Execute live headless StarCraft 1.16.1 match via bw-test-mcp
    run_result = run_headless_scenario(
        cfg=test_cfg,
        scenario_name=scenario_name,
        build_jar=False,
        local_speed=0,
    )

    # 3. Verify declarative regression assertions
    assertions = dict(spec.get("assertions", {"max_exceptions": 0}))
    verdict = evaluate_regression_assertions(assertions=assertions, run_result=run_result)
    assert verdict["passed"], f"Regression assertions failed for {scenario_name}: {verdict['failures']}"
