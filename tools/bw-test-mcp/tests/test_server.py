from bw_test_mcp.server import check_environment, list_scenarios, mcp


def test_server_imports_and_registers_expected_tools():
    env = check_environment()
    assert "repo_dir" in env
    assert "starcraft_dir" in env
    assert "bwheadless" in env
    assert "java" in env

    scenarios = list_scenarios()["scenarios"]
    assert "melee_vs_zerg" in scenarios
    assert "micro_tanks_barracks_vision" in scenarios
    assert mcp is not None
