#!/usr/bin/env python3
"""Read a literal Android app version for GitHub Actions outputs."""

import re
import sys
from pathlib import Path


def read_version(text):
    names = re.findall(r"(?m)^[ \t]*versionName[ \t]*=[ \t]*(.*)$", text)
    codes = re.findall(r"(?m)^[ \t]*versionCode[ \t]*=[ \t]*(.*)$", text)
    if len(names) != 1 or not re.fullmatch(r'"[0-9]+\.[0-9]+\.[0-9]+"[ \t]*', names[0]):
        raise ValueError("Expected exactly one numeric x.y.z versionName.")
    if len(codes) != 1 or not re.fullmatch(r"[0-9]+[ \t]*", codes[0]) or int(codes[0]) < 1:
        raise ValueError("Expected exactly one positive versionCode.")
    return names[0].strip()[1:-1], codes[0].strip()


def main():
    if len(sys.argv) != 2:
        raise SystemExit("Usage: read_app_version.py app/build.gradle.kts")
    try:
        name, code = read_version(Path(sys.argv[1]).read_text(encoding="utf-8"))
    except (OSError, ValueError) as error:
        raise SystemExit(str(error)) from error
    print(f"version_name={name}")
    print(f"version_code={code}")


if __name__ == "__main__":
    main()
