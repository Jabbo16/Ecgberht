from bw_test_mcp import server


def test_server_imports_and_registers_expected_tools():
    env = server.check_environment()
    assert "repo_dir" in env
    assert "starcraft_dir" in env
    assert "bwheadless" in env
    assert "java" in env
    assert "installed_opponent_bots" in env

    scenarios = server.list_scenarios()["scenarios"]
    for expected in (
        "melee_vs_zerg",
        "melee_vs_protoss",
        "melee_vs_terran",
        "melee_vs_terran_mech",
        "mirror_tvt_bio",
        "bot_vs_zerg_bot",
        "bot_vs_protoss_bot",
        "bot_vs_terran_bot",
        "ums_marines_5v5",
        "ums_dragoons_zealots",
        "ums_6_zerglings_vs_base",
        "ums_eco_terran_bench",
    ):
        assert expected in scenarios, f"Missing scenario: {expected}"

    for tool_name in (
        "check_environment",
        "configure_environment",
        "list_scenarios",
        "run_scenario",
        "list_runs",
        "analyze_run",
        "query_cherryvis",
        "analyze_replay",
        "list_sscait_bots",
        "download_sscait_bot",
        "list_local_bots",
        "install_local_bot",
        "list_basil_games",
        "download_basil_replays",
        "analyze_basil_games",
    ):
        assert hasattr(server, tool_name), f"Missing MCP tool function: {tool_name}"

    assert server.mcp is not None
