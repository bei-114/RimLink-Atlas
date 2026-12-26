"""Test the launcher with stand-in applications in an isolated, non-ASCII directory."""
import argparse
from pathlib import Path
import subprocess
import sys
import tempfile

root = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(root / "Integration"))
from BuildLauncher import build

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--screens", type=Path)
    args = parser.parse_args()
    with tempfile.TemporaryDirectory(prefix="RimLink 双开 ") as name:
        folder = Path(name)
        exe = build(folder / "LauncherChecks.exe", test=True)
        screens = args.screens.resolve() if args.screens else folder
        screens.mkdir(exist_ok=True, parents=True)
        subprocess.run([str(exe), str(root), str(screens)], check=True, timeout=40)

if __name__ == "__main__":
    main()
