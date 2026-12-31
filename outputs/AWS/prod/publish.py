"""Request a verified founder-site release from the private GitHub workflow."""
from pathlib import Path
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[3] / "ci"))
from dispatch import main


if __name__ == "__main__":
    raise SystemExit(main(scope="founder"))
