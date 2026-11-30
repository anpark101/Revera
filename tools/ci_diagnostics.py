#!/usr/bin/env python3
"""Expose Gradle failures through the Checks API as well as the full runner log."""
import pathlib
import sys

lines = pathlib.Path(sys.argv[1]).read_text(errors="replace").splitlines()
selected = [line for line in lines if " FAILED" in line or line.startswith("e: ")]
selected += lines[-120:]
for start in range(0, len(selected), 20):
    text = "\n".join(selected[start:start + 20])
    text = text.replace("%", "%25").replace("\r", "%0D").replace("\n", "%0A")
    print("::error title=Gradle diagnostics::" + text)
