from __future__ import annotations

import os
import sys
from pathlib import Path

import pytest

from bw_map_mcp.config import DEFAULT_REPO_ROOT, SPECS_DIR, resolve_map_config, validate_scenario_name
from bw_map_mcp.openbw import check_openbw_environment, run_openbw_scenario
from bw_map_mcp.regression import evaluate_regression_assertions
from bw_map_mcp.spec_compiler import build_scenario_suite, load_spec_file

BW_TEST_MCP_SRC = DEFAULT_REPO_ROOT / "tools" / "bw-test-mcp" / "src"


def _spec_files() -> list[Path]:
    # Read SPECS_DIR directly without parsing local_config.json at pytest collection time
    if not SPECS_DIR.exists():
        return []
    return sorted(SPECS_DIR.glob("*.json"))


def _resolve_e2e_backend() -> str:
    return os.environ.get("BW_E2E_BACKEND", "auto").strip().lower()


@pytest.mark.e2e
@pytest.mark.parametrize("spec_path", _spec_files(), ids=lambda p: p.stem)
def test_e2e_bot_regression_scenario(spec_path: Path) -> None:
    """
    Opt-in end-to-end regression suite (`pytest -m e2e`).
    Supports `BW_E2E_BACKEND=auto|bwheadless|openbw`:
    - `bwheadless` (preferred for full UMS trigger parity): runs via `bw-test-mcp`.
    - `openbw` (alternative native Linux/cross-platform headless backend): runs via `openbw.run_openbw_scenario`.
    """
    backend = _resolve_e2e_backend()
    if backend not in ("auto", "bwheadless", "openbw"):
        raise ValueError(f"Unsupported BW_E2E_BACKEND={backend!r}; expected auto|bwheadless|openbw")

    map_cfg = resolve_map_config()
    spec = load_spec_file(spec_path)
    scenario_name = validate_scenario_name(str(spec.get("scenario_name") or spec_path.stem))
    raw_assertions = spec.get("assertions")
    assertions = dict(raw_assertions) if isinstance(raw_assertions, dict) else {"max_exceptions": 0}

    # Try bwheadless backend when requested or in auto mode
    if backend in ("auto", "bwheadless") and map_cfg.starcraft_dir and map_cfg.starcraft_dir.exists():
        if str(BW_TEST_MCP_SRC) not in sys.path:
            sys.path.insert(0, str(BW_TEST_MCP_SRC))

        from bw_test_mcp.config import resolve_config
        from bw_test_mcp.runner import run_headless_scenario

        test_cfg = resolve_config(starcraft_dir=str(map_cfg.starcraft_dir))
        bwh = test_cfg.resolved_bwheadless_exe
        if bwh and bwh.exists():
            suite = build_scenario_suite(
                map_cfg,
                names=[scenario_name],
                sync_to_starcraft=True,
                sync_to_openbw=False,
                sync_scenarios_json=True,
                render_preview=False,
            )
            assert not suite["errors"], suite["errors"]
            run_result = run_headless_scenario(
                cfg=test_cfg,
                scenario_name=scenario_name,
                build_jar=False,
                local_speed=0,
            )
            verdict = evaluate_regression_assertions(assertions=assertions, run_result=run_result)
            assert verdict["passed"], f"[bwheadless] Regression failed for {scenario_name}: {verdict['failures']}"
            return
        if backend == "bwheadless":
            pytest.skip("bwheadless executable not found locally; skipping bwheadless E2E test.")

    # Try OpenBW backend when requested or as auto fallback
    if backend in ("auto", "openbw"):
        obw_env = check_openbw_environment(map_cfg)
        if obw_env["ready"]:
            suite = build_scenario_suite(
                map_cfg,
                names=[scenario_name],
                sync_to_starcraft=False,
                sync_to_openbw=False,
                sync_scenarios_json=False,
                render_preview=False,
            )
            assert not suite["errors"], suite["errors"]
            scx_path = Path(suite["compiled"][0]["dist_scx_path"])
            run_result = run_openbw_scenario(
                cfg=map_cfg,
                scenario_name=scenario_name,
                map_scx_path=scx_path,
                scenario_cfg=dict(spec.get("scenario") or {}),
            )
            verdict = evaluate_regression_assertions(assertions=assertions, run_result=run_result)
            assert verdict["passed"], f"[openbw] Regression failed for {scenario_name}: {verdict['failures']}"
            return
        if backend == "openbw":
            pytest.skip(f"OpenBW environment is not ready: {obw_env}")

    pytest.skip(
        "Neither StarCraft 1.16.1 + bwheadless (STARCRAFT_DIR) nor OpenBW (OPENBW_DIR + BWAPILauncher + MPQs + bridge) "
        "is configured locally; skipping live E2E regression test."
    )
