#!/usr/bin/env bash
# Fails when tools/replay/pom.xml and the root pom.xml disagree on the versions they
# must share (v4 E.1): the Spring Boot parent (which manages Jackson 3 and JUnit),
# Checkstyle, the Checkstyle plugin and the SpotBugs plugin. Both projects check the
# same checkstyle.xml, so a different Checkstyle could pass one and fail the other.
#
# Dependabot watches the two poms separately and opens one PR for each. Merge them
# together, or this check fails on the one merged first.
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"

python3 - "$REPO_ROOT/pom.xml" "$REPO_ROOT/tools/replay/pom.xml" <<'EOF'
import sys
import xml.etree.ElementTree as ET

NS = {"m": "http://maven.apache.org/POM/4.0.0"}


def versions(path):
    root = ET.parse(path).getroot()
    found = {"parent": root.findtext("m:parent/m:version", namespaces=NS)}
    for name in ("checkstyle.version", "spotbugs-maven-plugin.version"):
        found[name] = root.findtext(f"m:properties/m:{name}", namespaces=NS)
    for plugin in root.iterfind("m:build/m:plugins/m:plugin", NS):
        if plugin.findtext("m:artifactId", namespaces=NS) == "maven-checkstyle-plugin":
            found["maven-checkstyle-plugin"] = plugin.findtext("m:version", namespaces=NS)
    return found


gateway, replay = versions(sys.argv[1]), versions(sys.argv[2])
failed = False
for name, expected in gateway.items():
    actual = replay.get(name)
    if expected is None or actual != expected:
        print(f"  FAIL {name}: pom.xml {expected}, tools/replay/pom.xml {actual}")
        failed = True
    else:
        print(f"  PASS {name} {actual}")
sys.exit(1 if failed else 0)
EOF
