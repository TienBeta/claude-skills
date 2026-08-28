#!/usr/bin/env python3
"""Scan a Gradle dependency tree against OSV.dev.

    ./gradlew :app:dependencies --configuration productionReleaseRuntimeClasspath > deps.txt
    python3 osv_scan.py deps.txt result.json

Reads the *release runtime* classpath, not `dependencies` with no argument — the latter mixes in
test and compile-only configurations and inflates the result with artifacts that never ship.

Resolves Gradle's `1.19.0 -> 1.39.2` conflict arrows to the version that actually wins, and skips
`(*)` back-references and `(c)` constraint entries so each artifact is queried once.

A hit is the *start* of the investigation, not the finding. R8 usually strips the vulnerable code
before it reaches the APK — confirm with apkanalyzer before reporting anything:

    apkanalyzer dex packages --defined-only app-release.apk | grep '^C.*<package prefix>'
"""
import json
import re
import sys
import urllib.request

BATCH = 100
OSV = "https://api.osv.dev/v1/querybatch"


def parse(path):
    """Gradle tree line -> {"group:artifact": winning_version}."""
    pkgs = {}
    for line in open(path):
        m = re.search(r"--- ([A-Za-z0-9_.\-]+):([A-Za-z0-9_.\-]+):(\S+)(.*)$", line)
        if not m:
            continue
        group, artifact, version, rest = m.groups()
        if "(c)" in rest:                      # constraint, not a resolved node
            continue
        arrow = re.search(r"->\s*(\S+)", rest)  # conflict resolution wins
        if arrow:
            version = arrow.group(1)
        if version.startswith("("):            # (*) back-reference, (n) not resolved
            continue
        pkgs[f"{group}:{artifact}"] = version.rstrip()
    return pkgs


def query(pkgs):
    items = list(pkgs.items())
    found = {}
    for i in range(0, len(items), BATCH):
        chunk = items[i:i + BATCH]
        body = json.dumps({
            "queries": [
                {"package": {"name": k, "ecosystem": "Maven"}, "version": v}
                for k, v in chunk
            ]
        }).encode()
        req = urllib.request.Request(
            OSV, data=body, headers={"Content-Type": "application/json"}
        )
        results = json.load(urllib.request.urlopen(req, timeout=90)).get("results", [])
        for (k, v), result in zip(chunk, results):
            vulns = result.get("vulns", [])
            if vulns:
                found[f"{k}:{v}"] = [x["id"] for x in vulns]
    return found


def main():
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    pkgs = parse(sys.argv[1])
    print(f"{len(pkgs)} unique artifacts", file=sys.stderr)
    found = query(pkgs)
    json.dump({"artifacts": pkgs, "vulnerable": found}, open(sys.argv[2], "w"), indent=1)
    print(f"{len(found)} with advisories", file=sys.stderr)
    for k, v in found.items():
        print(f"  {k} -> {','.join(v)}", file=sys.stderr)


if __name__ == "__main__":
    main()
