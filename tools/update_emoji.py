"""Refresh the bundled GitHub emoji catalog with gh. Run from the repository root."""

import json
from pathlib import Path
import re
import subprocess

GEMOJI = "fadaeaf1f1a9be82b321316a6c5502e43138b2f6"
ASSETS = "https://github.githubassets.com/images/icons/emoji/"


def fetch(path):
    return subprocess.check_output(
        ["gh", "api", "-H", "Accept: application/vnd.github.raw+json", path], text=True
    )


def catalog(records, github):
    rows = []
    seen = set()
    for item in records:
        names = item["aliases"]
        for name in names:
            if name in seen or not github.get(name, "").startswith(ASSETS + "unicode/"):
                raise ValueError(f"Unexpected Unicode alias {name}")
            seen.add(name)
        codes = "-".join(f"{ord(c):x}" for c in item["emoji"])
        rows.append(f"{','.join(names)}\t{codes}")
    for name in sorted(github.keys() - seen):
        if github[name] != f"{ASSETS}{name}.png?v8":
            raise ValueError(f"Check new GitHub emoji {name} and the pinned gemoji revision")
        rows.append(f"{name}\tpng")
    if not all(re.fullmatch(r"[a-z0-9_+-]{1,64}", name) for name in github):
        raise ValueError("Unexpected emoji name")
    return "\n".join(rows) + "\n"


if __name__ == "__main__":
    base = "repos/github/gemoji/contents/"
    data = json.loads(fetch(f"{base}db/emoji.json?ref={GEMOJI}"))
    table = catalog(data, json.loads(fetch("emojis")))
    license_text = fetch(f"{base}LICENSE?ref={GEMOJI}")
    main = Path("app/src/main")
    (main / "resources").mkdir(exist_ok=True)
    (main / "resources/github-emojis.tsv").write_text(table, encoding="utf-8")
    (main / "assets/licenses/gemoji-MIT.txt").write_text(license_text, encoding="utf-8")
