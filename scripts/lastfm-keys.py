"""Puts Jam's Last.fm application into a packaged copy of extensions/jam-lastfm/main.js.

    python3 scripts/lastfm-keys.py <path to main.js>

Reads LASTFM_API_KEY and LASTFM_API_SECRET from the environment (repository secrets in CI). Without them the file is left
as it is, and the scrobbler asks for a key in its settings. Never run it on the repository's own copy."""

import os
import re
import sys


def main() -> int:
    key = os.environ.get("LASTFM_API_KEY", "").strip()
    secret = os.environ.get("LASTFM_API_SECRET", "").strip()
    if not key or not secret:
        print("::warning::LASTFM_API_KEY / LASTFM_API_SECRET not set: people enter their own key in Jam's settings")
        return 0
    if not re.fullmatch(r"[0-9a-fA-F]{32}", key) or not re.fullmatch(r"[0-9a-fA-F]{32}", secret):
        print("::error::the Last.fm key and secret are 32 hexadecimal digits each")
        return 1
    path = sys.argv[1]
    with open(path, encoding="utf-8") as handle:
        text = handle.read()
    for name, value in (("JAM_KEY", key), ("JAM_SECRET", secret)):
        text, count = re.subn(rf'const {name} = "";', f'const {name} = "{value}";', text)
        if count != 1:
            print(f"::error::{name} not found in {path}")
            return 1
    with open(path, "w", encoding="utf-8", newline="") as handle:
        handle.write(text)
    print("Last.fm: Jam's application key is in the package")
    return 0


if __name__ == "__main__":
    sys.exit(main())
