#!/usr/bin/env python3
"""Read the Android app version from supported literal or manulConfigValue defaults."""

import re
import sys
from pathlib import Path


def _single_assignment(text, key):
    matches = re.findall(rf"(?m)^[ \t]*{key}[ \t]*=[ \t]*(.*)$", text)
    if len(matches) != 1:
        raise ValueError(f"Expected exactly one {key} assignment.")
    return matches[0].strip()


def _read_default(expression, key):
    if key == "manulVersionCode":
        numeric = re.fullmatch(r"[0-9]+", expression)
        if numeric:
            return numeric.group(0)
    else:
        literal = re.fullmatch(r'"([0-9]+(?:\\.[0-9]+)*)"', expression)
        if literal:
            return literal.group(1)
    configured = re.fullmatch(
        rf'manulConfigValue\("{key}",[ \t]*"([0-9]+(?:\\.[0-9]+)*)"\)(?:\\.toInt\\(\\))?',
        expression,
    )
    if configured:
        return configured.group(1)
    raise ValueError(f"Unsupported {key} expression; expected a numeric literal or manulConfigValue default.")


def read_version(text):
    name_expr = _single_assignment(text, "versionName")
    code_expr = _single_assignment(text, "versionCode")
    name = _read_default(name_expr, "manulVersionName")
    code = _read_default(code_expr, "manulVersionCode")
    if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", name):
        raise ValueError("Expected a numeric x.y.z versionName.")
    if int(code) < 1:
        raise ValueError("Expected a positive versionCode.")
    return name, code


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
