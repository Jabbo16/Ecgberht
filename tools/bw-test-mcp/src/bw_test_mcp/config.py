from __future__ import annotations

import json
import os
import shutil
import subprocess
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any, Dict, List, Optional


MCP_ROOT = Path(__file__).resolve().parents[2]
DEFAULT_REPO_ROOT = MCP_ROOT.parents[1]
LOCAL_CONFIG_PATH = MCP_ROOT / "local_config.json"
SCENARIOS_PATH = MCP_ROOT / "scenarios.json"
RUNS_DIR = MCP_ROOT / "runs"


@dataclass
class EnvConfig:
    repo_dir: Path
    starcraft_dir: Optional[Path] = None
    bwheadless_exe: Optional[Path] = None
    bwapi_dll: Optional[Path] = None
    screp_exe: Optional[Path] = None
    java_home: Optional[Path] = None
    bwheadless_extra_args: List[str] = field(default_factory=list)
    default_timeout_seconds: int = 300

    @property
    def java_exe(self) -> Optional[Path]:
        if self.java_home:
            cand = self.java_home / "bin" / ("java.exe" if os.name == "nt" else "java")
            if cand.exists():
                return cand
        found = shutil.which("java")
        return Path(found) if found else None

    @property
    def starcraft_exe(self) -> Optional[Path]:
        if not self.starcraft_dir:
            return None
        cand = self.starcraft_dir / "StarCraft.exe"
        return cand if cand.exists() else cand

    @property
    def bwapi_ini(self) -> Optional[Path]:
        if not self.starcraft_dir:
            return None
        return self.starcraft_dir / "bwapi-data" / "bwapi.ini"

    @property
    def resolved_bwapi_dll(self) -> Optional[Path]:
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
    def resolved_bwheadless_exe(self) -> Optional[Path]:
        if self.bwheadless_exe:
            return self.bwheadless_exe
        if self.starcraft_dir:
            for name in ("bwheadless-lf3.exe", "bwheadless_lf3.exe", "bwheadless.exe"):
                cand = self.starcraft_dir / name
                if cand.exists():
                    return cand
        for cand in (
            MCP_ROOT / "bin" / "bwheadless-lf3.exe",
            MCP_ROOT / "bin" / "bwheadless.exe",
        ):
            if cand.exists():
                return cand
        found = shutil.which("bwheadless") or shutil.which("bwheadless.exe")
        return Path(found) if found else None

    @property
    def resolved_screp_exe(self) -> Optional[Path]:
        if self.screp_exe:
            return self.screp_exe
        local_bin = MCP_ROOT / "bin" / "screp.exe"
        if local_bin.exists():
            return local_bin
        found = shutil.which("screp") or shutil.which("screp.exe")
        return Path(found) if found else None

    @property
    def bot_jar(self) -> Path:
        return self.repo_dir / "build" / "libs" / "Ecgberht.jar"

    @property
    def bot_config_json(self) -> Path:
        return self.repo_dir / "config.json"


def load_local_config(config_path: Path = LOCAL_CONFIG_PATH) -> Dict[str, Any]:
    if not config_path.exists():
        return {}
    try:
        data = json.loads(config_path.read_text(encoding="utf-8"))
        return data if isinstance(data, dict) else {}
    except Exception:
        return {}


def save_local_config(updates: Dict[str, Any], config_path: Path = LOCAL_CONFIG_PATH) -> Dict[str, Any]:
    current = load_local_config(config_path)
    for k, v in updates.items():
        if v is not None:
            current[k] = v
    config_path.write_text(json.dumps(current, indent=2) + "\n", encoding="utf-8")
    return current


def discover_mise_java_home(repo_dir: Path) -> Optional[Path]:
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
    candidates: List[Path] = []
    local_app_data = os.environ.get("LOCALAPPDATA")
    if local_app_data:
        candidates.append(Path(local_app_data) / "mise" / "installs" / "java")
    candidates.append(Path.home() / ".local" / "share" / "mise" / "installs" / "java")

    for base in candidates:
        if not base.exists():
            continue
        installs = sorted(
            [p for p in base.iterdir() if p.is_dir()],
            key=lambda p: (0 if "8." in p.name or "-8" in p.name else 1, p.name),
        )
        for inst in installs:
            if (inst / "bin" / ("java.exe" if os.name == "nt" else "java")).exists():
                return inst
    return None


def _pick_path(*values: Optional[str]) -> Optional[Path]:
    for val in values:
        if val and str(val).strip():
            return Path(str(val).strip())
    return None


def resolve_config(
    starcraft_dir: Optional[str] = None,
    bwheadless_exe: Optional[str] = None,
    bwapi_dll: Optional[str] = None,
    screp_exe: Optional[str] = None,
    java_home: Optional[str] = None,
    repo_dir: Optional[str] = None,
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

    return EnvConfig(
        repo_dir=resolved_repo,
        starcraft_dir=resolved_sc,
        bwheadless_exe=resolved_bwh,
        bwapi_dll=resolved_dll,
        screp_exe=resolved_screp,
        java_home=resolved_java,
        bwheadless_extra_args=[str(a) for a in extra_args],
        default_timeout_seconds=timeout_s,
    )
