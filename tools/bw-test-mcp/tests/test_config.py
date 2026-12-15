from pathlib import Path

from bw_test_mcp.config import resolve_config, save_local_config


def test_config_resolution_prefers_args_then_env_then_local_file(tmp_path: Path, monkeypatch):
    sc_dir = tmp_path / "StarCraft"
    sc_dir.mkdir()
    (sc_dir / "bwheadless-lf3.exe").write_bytes(b"MZ")

    local_cfg = tmp_path / "local_config.json"
    save_local_config({"starcraft_dir": str(sc_dir)}, config_path=local_cfg)

    monkeypatch.delenv("STARCRAFT_DIR", raising=False)
    monkeypatch.delenv("BW_STARCRAFT_DIR", raising=False)
    monkeypatch.delenv("BWHEADLESS_EXE", raising=False)

    cfg = resolve_config(config_path=local_cfg)
    assert cfg.starcraft_dir == sc_dir
    assert cfg.resolved_bwheadless_exe == sc_dir / "bwheadless-lf3.exe"

    # Env var overrides local_config.json
    other_sc = tmp_path / "StarCraftOther"
    other_sc.mkdir()
    monkeypatch.setenv("STARCRAFT_DIR", str(other_sc))
    cfg_env = resolve_config(config_path=local_cfg)
    assert cfg_env.starcraft_dir == other_sc

    # Explicit parameter overrides env var
    explicit_sc = tmp_path / "StarCraftExplicit"
    cfg_arg = resolve_config(starcraft_dir=str(explicit_sc), config_path=local_cfg)
    assert cfg_arg.starcraft_dir == explicit_sc


def test_generated_maps_subdir_resolution_and_sanitization(tmp_path: Path, monkeypatch):
    repo = tmp_path / "repo"
    bw_map_cfg = repo / "tools" / "bw-map-mcp" / "local_config.json"
    bw_map_cfg.parent.mkdir(parents=True)
    bw_map_cfg.write_text('{"generated_maps_subdir": "maps/BroodWar/custom_gen"}\n', encoding="utf-8")

    monkeypatch.delenv("BW_MAP_GENERATED_SUBDIR", raising=False)
    local_cfg = tmp_path / "local_config.json"

    cfg = resolve_config(repo_dir=str(repo), config_path=local_cfg)
    assert cfg.generated_maps_subdir == "maps/BroodWar/custom_gen"
    assert cfg.bw_map_dist_dir == repo / "tools" / "bw-map-mcp" / "dist"
    assert cfg.bw_map_specs_dir == repo / "tools" / "bw-map-mcp" / "specs"

    # Path traversal in env var falls back safely to default
    monkeypatch.setenv("BW_MAP_GENERATED_SUBDIR", "../../etc")
    cfg_safe = resolve_config(repo_dir=str(repo), config_path=local_cfg)
    assert cfg_safe.generated_maps_subdir == "maps/BroodWar/test/generated"
