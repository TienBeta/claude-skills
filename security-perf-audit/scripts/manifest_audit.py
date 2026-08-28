#!/usr/bin/env python3
"""Report what the *merged* manifest actually declares, and which library put it there.

    ./gradlew :app:processProductionReleaseMainManifest
    python3 manifest_audit.py app/build/intermediates/merged_manifest/productionRelease/*/AndroidManifest.xml

The merged manifest is the only honest source. An app's own AndroidManifest.xml says nothing about
the permissions, exported components and backup rules that ten mediation adapters inject into it —
and those are most of what a Play reviewer and a Data safety form care about.

Pass the matching merger report as a second argument to attribute each permission to the library
that contributed it:

    app/build/outputs/logs/manifest-merger-<flavor>-<buildtype>-report.txt
"""
import re
import sys
from pathlib import Path

# Permissions worth a second look wherever they appear, with why.
NOTABLE = {
    "android.permission.QUERY_ALL_PACKAGES":
        "Play restricts this to antivirus/file manager/browser/launcher. If the code only ever "
        "resolves launcher activities, a <queries> element replaces it.",
    "android.permission.READ_BASIC_PHONE_STATE": "telephony info; usually injected by an ad adapter",
    "android.permission.READ_PHONE_STATE": "runtime permission; declare in Data safety",
    "android.permission.PACKAGE_USAGE_STATS": "special access; needs an in-app rationale screen",
    "android.permission.WRITE_SETTINGS": "special access; needs an in-app rationale screen",
    "android.permission.SYSTEM_ALERT_WINDOW": "special access, and a common Play rejection",
    "android.permission.REQUEST_INSTALL_PACKAGES": "high-risk; Play requires a declaration",
    "com.google.android.gms.permission.AD_ID": "declare advertising ID in Data safety",
    "android.permission.READ_EXTERNAL_STORAGE": "scoped storage era; check it is still needed",
    "android.permission.WRITE_EXTERNAL_STORAGE": "scoped storage era; check it is still needed",
}

# <application> attributes whose *absence* is itself the finding.
APP_ATTRS = [
    ("android:allowBackup", "true is the default; without rules the whole data dir is backed up"),
    ("android:fullBackupContent", "backup contents below API 31"),
    ("android:dataExtractionRules", "backup and device-transfer contents on API 31+"),
    ("android:debuggable", "must be absent from a release manifest"),
    ("android:usesCleartextTraffic", "absent is correct at targetSdk>=28"),
    ("android:networkSecurityConfig", "optional; note it if present"),
]


def blame(report_path):
    """permission -> every source that declared it, from the manifest merger report.

    A permission can be declared by the app *and* injected by several libraries. Keeping only one
    source hides the app's own declaration behind whichever library happened to be last, which
    inverts the finding: an SDK-injected permission you cannot remove reads very differently from
    one the app asked for.
    """
    if not report_path or not Path(report_path).is_file():
        return {}
    owner, text = {}, Path(report_path).read_text(errors="replace")
    for block in text.split("uses-permission#")[1:]:
        name = block.split("\n", 1)[0].strip()
        sources = owner.setdefault(name, [])
        # Only the node's own attribution lines, which sit at column 0. Each node is followed by
        # tab-indented attribute sub-blocks carrying ADDED/MERGED lines of their own; reading those
        # as sources is what turns four contributors into hundreds.
        for line in block.split("\n")[1:]:
            if line[:1].isspace():
                break
            m = re.match(r"(?:ADDED|MERGED|IMPLIED) from (.*)$", line)
            if not m:
                continue
            lib = re.match(r"\[([^\]]+)\]", m.group(1))
            src = lib.group(1) if lib else "app manifest"
            if src not in sources:
                sources.append(src)
    return owner


def describe(sources):
    """Short attribution: the app's own declaration is the part that matters most."""
    if not sources:
        return ""
    own = "app manifest" in sources
    libs = [s for s in sources if s != "app manifest"]
    if own and libs:
        return f"app manifest, and {len(libs)} librar{'y' if len(libs) == 1 else 'ies'}"
    if own:
        return "app manifest"
    return libs[0] if len(libs) == 1 else f"{libs[0]} +{len(libs) - 1} more"


def main():
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    manifest = Path(sys.argv[1]).read_text(errors="replace")
    owner = blame(sys.argv[2] if len(sys.argv) > 2 else None)

    perms = sorted(set(re.findall(r'<uses-permission[^>]*android:name="([^"]+)"', manifest)))
    print(f"PERMISSIONS ({len(perms)})")
    for p in perms:
        src = describe(owner.get(p, []))
        flag = "  <-- " + NOTABLE[p] if p in NOTABLE else ""
        print(f"  {p}{f'   [{src}]' if src else ''}{flag}")

    app_open = manifest[manifest.find("<application"):]
    app_open = app_open[:app_open.find(">") + 1]
    print("\nAPPLICATION")
    for attr, why in APP_ATTRS:
        m = re.search(re.escape(attr) + r'="([^"]*)"', app_open)
        print(f"  {attr:32s} {m.group(1) if m else '(absent)':28s} {why}")

    print("\nEXPORTED COMPONENTS")
    for m in re.finditer(r"<(activity|service|receiver|provider)\b[^>]*?>", manifest, re.S):
        tag = m.group(0)
        if 'android:exported="true"' not in tag:
            continue
        name = re.search(r'android:name="([^"]+)"', tag)
        perm = re.search(r'android:permission="([^"]+)"', tag)
        print(f"  {m.group(1):9s} {name.group(1) if name else '?'}"
              f"{'   permission=' + perm.group(1) if perm else ''}")

    print("\nQUERIES: "
          + ("declared" if "<queries>" in manifest else "none")
          + " (SDKs add their own; only the app's own entry is yours to justify)")


if __name__ == "__main__":
    main()
