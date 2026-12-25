from __future__ import annotations

import json
import os
import re
import shutil
import subprocess
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

MCP_ROOT = Path(__file__).resolve().parents[2]
DEFAULT_REPO_ROOT = MCP_ROOT.parents[1]
LOCAL_CONFIG_PATH = MCP_ROOT / "local_config.json"
SCENARIOS_PATH = MCP_ROOT / "scenarios.json"
RUNS_DIR = MCP_ROOT / "runs"
DEFAULT_GENERATED_MAPS_SUBDIR = "maps/BroodWar/test/generated"

_CONTROL_CHARS_RE = re.compile(r"[\x00-\x1f\x7f-\x9f]")
_WINDOWS_DRIVE_RE = re.compile(r"^[A-Za-z]:")


def normalize_generated_maps_subdir(subdir: str | None) -> str:
    """Validate and normalize the relative subdir used by bw-map-mcp for generated maps."""
    if not subdir or not isinstance(subdir, str):
        return DEFAULT_GENERATED_MAPS_SUBDIR
    if _CONTROL_CHARS_RE.search(subdir):
        return DEFAULT_GENERATED_MAPS_SUBDIR
    norm = subdir.replace("\\", "/").strip("/")
    if not norm or _WINDOWS_DRIVE_RE.match(norm):
        return DEFAULT_GENERATED_MAPS_SUBDIR
    parts = norm.split("/")
    if any(part in ("", ".", "..") for part in parts):
        return DEFAULT_GENERATED_MAPS_SUBDIR
    return "/".join(parts)


@dataclass
class EnvConfig:
    repo_dir: Path
    starcraft_dir: Path | None = None
    bwheadless_exe: Path | None = None
    bwapi_dll: Path | None = None
    screp_exe: Path | None = None
    java_home: Path | None = None
    bwheadless_extra_args: list[str] = field(default_factory=list)
    default_timeout_seconds: int = 300
    wsl_distro: str = "Ubuntu"
    scbw_venv: str = "~/scbw-venv"
    scbw_dir: str = "~/.scbw"
    generated_maps_subdir: str = DEFAULT_GENERATED_MAPS_SUBDIR

    @property
    def bw_map_mcp_dir(self) -> Path:
        return self.repo_dir / "tools" / "bw-map-mcp"

    @property
    def bw_map_specs_dir(self) -> Path:
        return self.bw_map_mcp_dir / "specs"

    @property
    def bw_map_dist_dir(self) -> Path:
        return self.bw_map_mcp_dir / "dist"

    @property
    def starcraft_generated_maps_dir(self) -> Path | None:
        if not self.starcraft_dir:
            return None
        safe_subdir = normalize_generated_maps_subdir(self.generated_maps_subdir)
        candidate = (self.starcraft_dir / safe_subdir).resolve()
        if not candidate.is_relative_to(self.starcraft_dir.resolve()):
            return None
        return candidate

    @property
    def java_exe(self) -> Path | None:
        if self.java_home:
            cand = self.java_home / "bin" / ("java.exe" if os.name == "nt" else "java")
            if cand.exists():
                return cand
        found = shutil.which("java")
        return Path(found) if found else None

    @property
    def starcraft_exe(self) -> Path | None:
        if not self.starcraft_dir:
            return None
        cand = self.starcraft_dir / "StarCraft.exe"
        return cand if cand.exists() else cand

    @property
    def bwapi_ini(self) -> Path | None:
        if not self.starcraft_dir:
            return None
        return self.starcraft_dir / "bwapi-data" / "bwapi.ini"

    @property
    def resolved_bwapi_dll(self) -> Path | None:
        if self.bwapi_dll:
            return self.bwapi_dll
        if self.starcraft_dir:
            for rel in ("bwapi-data/BWAPI.dll", "BWAPI.dll"):
                cand = self.starcraft_dir / rel
                if cand.exists():
                    return cand
            return self.starcraft_dir / "bwapi-data" / "BWAPI.dll"
        return None

    @property
    def resolved_bwheadless_exe(self) -> Path | None:
        if self.bwheadless_exe:
            return self.bwheadless_exe
        if self.starcraft_dir:
            for name in ("bwheadless_lf3.exe", "bwheadless-lf3.exe", "bwheadless.exe"):
                cand = self.starcraft_dir / name
                if cand.exists():
                    return cand
        for cand in (
            MCP_ROOT / "bin" / "bwheadless_lf3.exe",
            MCP_ROOT / "bin" / "bwheadless-lf3.exe",
            MCP_ROOT / "bin" / "bwheadless.exe",
        ):
            if cand.exists():
                return cand
        found = shutil.which("bwheadless") or shutil.which("bwheadless.exe")
        return Path(found) if found else None

    @property
    def resolved_screp_exe(self) -> Path | None:
        if self.screp_exe:
            return self.screp_exe
        local_bin = MCP_ROOT / "bin" / "screp.exe"
        if local_bin.exists():
            return local_bin
        found = shutil.which("screp", path=str(MCP_ROOT / "bin")) or shutil.which("screp") or shutil.which("screp.exe")
        return Path(found) if found else None

    @property
    def bot_jar(self) -> Path:
        return self.repo_dir / "build" / "libs" / "Ecgberht.jar"

    @property
    def bot_config_json(self) -> Path:
        return self.repo_dir / "config.json"


def load_local_config(config_path: Path = LOCAL_CONFIG_PATH) -> dict[str, Any]:
    if not config_path.exists():
        return {}
    try:
        data = json.loads(config_path.read_text(encoding="utf-8"))
        return data if isinstance(data, dict) else {}
    except Exception:
        return {}


def save_local_config(updates: dict[str, Any], config_path: Path = LOCAL_CONFIG_PATH) -> dict[str, Any]:
    current = load_local_config(config_path)
    for k, v in updates.items():
        if v is not None:
            current[k] = v
    config_path.write_text(json.dumps(current, indent=2) + "\n", encoding="utf-8")
    return current


def discover_mise_java_home(repo_dir: Path) -> Path | None:
    """Resolve the exact JDK managed by mise for Ecgberht."""
    mise_exe = shutil.which("mise") or shutil.which("mise.exe")
    if mise_exe:
        try:
            proc = subprocess.run(
                [mise_exe, "where", "java"],
                cwd=str(repo_dir),
                capture_output=True,
                text=True,
                timeout=5,
            )
            if proc.returncode == 0:
                out = proc.stdout.strip()
                if out and Path(out).exists():
                    return Path(out)
        except Exception:
            pass

    # Fallback: inspect standard mise installs directory on Windows / Linux
    candidates: list[Path] = []
    local_app_data = os.environ.get("LOCALAPPDATA")
    if local_app_data:
        candidates.append(Path(local_app_data) / "mise" / "installs" / "java")
    candidates.append(Path.home() / ".local" / "share" / "mise" / "installs" / "java")

    for base in candidates:
        if not base.exists():
            continue
        installs = sorted(
            [p for p in base.iterdir() if p.is_dir()],
            # Java 8 first, such as "8.0.442", "1.8.0" or "temurin-8.0.442", but not "18.0.2"
            key=lambda p: (0 if re.match(r"(?:[a-z_]+-)*(?:1\.)?8(?!\d)", p.name) else 1, p.name),
        )
        for inst in installs:
            if (inst / "bin" / ("java.exe" if os.name == "nt" else "java")).exists():
                return inst
    return None


def _pick_path(*values: str | None) -> Path | None:
    for val in values:
        if val and str(val).strip():
            return Path(str(val).strip())
    return None


def resolve_config(
    starcraft_dir: str | None = None,
    bwheadless_exe: str | None = None,
    bwapi_dll: str | None = None,
    screp_exe: str | None = None,
    java_home: str | None = None,
    repo_dir: str | None = None,
    config_path: Path = LOCAL_CONFIG_PATH,
) -> EnvConfig:
    local = load_local_config(config_path)

    resolved_repo = _pick_path(
        repo_dir,
        os.environ.get("ECGBERHT_REPO_DIR"),
        local.get("repo_dir"),
        str(DEFAULT_REPO_ROOT),
    )
    assert resolved_repo is not None

    resolved_sc = _pick_path(
        starcraft_dir,
        os.environ.get("STARCRAFT_DIR"),
        os.environ.get("BW_STARCRAFT_DIR"),
        local.get("starcraft_dir"),
    )
    resolved_bwh = _pick_path(
        bwheadless_exe,
        os.environ.get("BWHEADLESS_EXE"),
        local.get("bwheadless_exe"),
    )
    resolved_dll = _pick_path(
        bwapi_dll,
        os.environ.get("BWAPI_DLL"),
        local.get("bwapi_dll"),
    )
    resolved_screp = _pick_path(
        screp_exe,
        os.environ.get("SCREP_EXE"),
        local.get("screp_exe"),
    )
    resolved_java = _pick_path(
        java_home,
        os.environ.get("ECGBERHT_JAVA_HOME"),
        local.get("java_home"),
        os.environ.get("JAVA_HOME"),
    )
    if resolved_java is None:
        resolved_java = discover_mise_java_home(resolved_repo)

    extra_args = local.get("bwheadless_extra_args", [])
    if not isinstance(extra_args, list):
        extra_args = []
    env_extra = os.environ.get("BWHEADLESS_EXTRA_ARGS", "").strip()
    if env_extra:
        extra_args = env_extra.split()

    timeout_s = int(local.get("default_timeout_seconds", 300))
    wsl_distro = str(
        os.environ.get("SC_DOCKER_WSL_DISTRO") or local.get("wsl_distro") or "Ubuntu"
    ).strip()
    scbw_venv = str(
        os.environ.get("SC_DOCKER_VENV") or local.get("scbw_venv") or "~/scbw-venv"
    ).strip()
    scbw_dir = str(
        os.environ.get("SC_DOCKER_DIR") or local.get("scbw_dir") or "~/.scbw"
    ).strip()

    bw_map_local = load_local_config(resolved_repo / "tools" / "bw-map-mcp" / "local_config.json")
    generated_maps_subdir = normalize_generated_maps_subdir(
        os.environ.get("BW_MAP_GENERATED_SUBDIR")
        or local.get("generated_maps_subdir")
        or bw_map_local.get("generated_maps_subdir")
        or DEFAULT_GENERATED_MAPS_SUBDIR
    )

    return EnvConfig(
        repo_dir=resolved_repo,
        starcraft_dir=resolved_sc,
        bwheadless_exe=resolved_bwh,
        bwapi_dll=resolved_dll,
        screp_exe=resolved_screp,
        java_home=resolved_java,
        bwheadless_extra_args=[str(a) for a in extra_args],
        default_timeout_seconds=timeout_s,
        wsl_distro=wsl_distro,
        scbw_venv=scbw_venv,
        scbw_dir=scbw_dir,
        generated_maps_subdir=generated_maps_subdir,
    )
