#!/usr/bin/env python3
"""Expose Gradle failures through the Checks API as well as the full runner log."""
import pathlib
import sys
import xml.etree.ElementTree as ET

lines = pathlib.Path(sys.argv[1]).read_text(errors="replace").splitlines()
selected = [line for line in lines if " FAILED" in line or line.startswith("e: ")]
for report in pathlib.Path('.').glob('**/build/test-results/**/TEST-*.xml'):
    try:
        suite = ET.parse(report).getroot()
    except (ET.ParseError, OSError):
        continue
    for case in suite.iter('testcase'):
        for failure in list(case.findall('failure')) + list(case.findall('error')):
            selected.append(f"{case.get('classname')}.{case.get('name')}: {failure.get('message', '')}")
            selected.extend((failure.text or '').splitlines()[:16])
selected += [line for line in lines if not line.startswith('w: ')][-80:]
for start in range(0, len(selected), 20):
    text = "\n".join(selected[start:start + 20])
    text = text.replace("%", "%25").replace("\r", "%0D").replace("\n", "%0A")
    print("::error title=Gradle diagnostics::" + text)
