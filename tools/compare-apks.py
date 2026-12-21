#!/usr/bin/env python3
"""Component-by-component equivalence check: manual APK vs Gradle APK.

Usage: compare-apks.py <aapt2> <manual.apk> <gradle.apk>

Compares, from `aapt2 dump xmltree AndroidManifest.xml` + zip listing:
package/version/sdk, permissions, activities/services/receivers/
providers (with meta-data children, e.g. ML Kit registrars), native
libs per ABI, asset and resource entry counts, APK size. Exit 1 on
any component difference; size/entry deltas are reported, not fatal.
"""
import re, subprocess, sys, zipfile

def manifest(aapt2, apk):
    out = subprocess.run([aapt2, "dump", "xmltree", apk, "--file",
                          "AndroidManifest.xml"], capture_output=True,
                         text=True).stdout
    return out

def norm(name):
    return 'dev.layali.tv' + name if name.startswith('.') else name

def parse(xml):
    comps, perms, meta = {}, set(), {}
    cur = None
    for line in xml.splitlines():
        m = re.search(r'E: (activity|service|receiver|provider|uses-permission|meta-data)\b', line)
        if m:
            cur = [m.group(1), None, []]
            continue
        m = re.search(r'A: \S*:name\([^)]*\)="([^"]+)"', line)
        if m and cur is not None:
            if cur[0] == 'uses-permission':
                perms.add(m.group(1)); cur = None
            elif cur[0] == 'meta-data':
                cur[1] = norm(m.group(1)); meta[cur[1]] = ''
            else:
                cur[1] = norm(m.group(1))
                comps.setdefault(cur[0], {})[cur[1]] = cur[2]
            continue
        m = re.search(r'A: \S*:value\([^)]*\)=(?:"([^"]+)"|(\S+))', line)
        if m and cur is not None and cur[0] == 'meta-data' and cur[1]:
            meta[cur[1]] = m.group(1) or m.group(2); cur = None
    return comps, perms, meta

def badging(aapt2, apk):
    out = subprocess.run([aapt2, "dump", "badging", apk],
                         capture_output=True, text=True).stdout
    keep = {}
    for line in out.splitlines():
        for k in ("package:", "sdkVersion:", "targetSdkVersion:"):
            if line.startswith(k):
                keep[k] = line.strip()
    return keep

def entries(apk):
    z = zipfile.ZipFile(apk)
    names = z.namelist()
    return {
        "total": len(names),
        "dex": sorted(n for n in names if n.endswith(".dex")),
        "native": sorted(n for n in names if n.startswith("lib/")),
        "assets": len([n for n in names if n.startswith("assets/")]),
        "res": len([n for n in names if n.startswith("res/")]),
    }

def main():
    aapt2, a, b = sys.argv[1], sys.argv[2], sys.argv[3]
    fail = 0
    ba, bb = badging(aapt2, a), badging(aapt2, b)
    print("== badging ==")
    for k in sorted(set(ba) | set(bb)):
        mark = "OK " if ba.get(k) == bb.get(k) else "DIFF"
        if mark == "DIFF": fail = 1
        print(f"{mark} {k} manual={ba.get(k)} gradle={bb.get(k)}")
    ca, pa, ma = parse(manifest(aapt2, a))
    cb, pb, mb = parse(manifest(aapt2, b))
    print("== permissions ==", len(pa), "vs", len(pb),
          "only-manual:", sorted(pa - pb), "only-gradle:", sorted(pb - pa))
    if pa != pb: fail = 1
    for kind in ("activity", "service", "receiver", "provider"):
        sa, sb = set(ca.get(kind, {})), set(cb.get(kind, {}))
        print(f"== {kind} == {len(sa)} vs {len(sb)}",
              "only-manual:", sorted(sa - sb), "only-gradle:", sorted(sb - sa))
        if sa != sb: fail = 1
    print("== meta-data ==", len(ma), "vs", len(mb),
          "only-manual:", sorted(set(ma) - set(mb)),
          "only-gradle:", sorted(set(mb) - set(ma)))
    if set(ma) != set(mb): fail = 1
    ea, eb = entries(a), entries(b)
    print("== entries ==")
    for k in ea:
        print(f"  {k}: manual={ea[k]} gradle={eb[k]}")
    if ea["native"] != eb["native"]:
        print("DIFF native libs"); fail = 1
    import os
    print("== size == manual", os.path.getsize(a), "gradle", os.path.getsize(b))
    print("EQUIVALENCE", "FAIL" if fail else "OK (components)")
    return fail

if __name__ == "__main__":
    sys.exit(main())
