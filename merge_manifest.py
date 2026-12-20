#!/usr/bin/env python3
"""Merge AAR manifests into the app manifest (manual aapt2 pipeline).

Usage:
    merge_manifest.py <app-manifest> <aar-dir> <out-manifest> [version.properties]

What it does — and why each part exists:

1. IDENTITY. The source AndroidManifest.xml carries no `package` and no
   version attributes any more (AGP 8 ignores them; two copies of the
   version already risked shipping an APK the updater never saw). This
   script injects `package` (aapt2 needs it) and the version from
   version.properties, which is the single source of truth shared with
   app/build.gradle and build-win.sh.

2. COMPONENTS. <application> children from every AAR are merged; ones
   with the same (tag, android:name) are MERGED (their children unioned)
   rather than skipped — several AARs declare the same discovery service
   with a DIFFERENT registrar meta-data, and dropping the later element
   silently removed those registrars (ML Kit then failed at runtime).

3. TOP-LEVEL ELEMENTS. <uses-permission>, <uses-feature> and <queries>
   declared by libraries are merged too. Before, only <application>
   children were copied, so any permission a future library needs would
   be dropped with no warning at all.

4. MANUAL-PIPELINE EXCEPTION. ML Kit's auto-init provider is skipped
   here because the manual APK does not embed the GMS/Firebase classes
   it pulls in (measured crash on GMS-less TV boxes). The Gradle build
   keeps it. This divergence is documented in docs/BUILD.md.
"""
import os
import sys
import xml.etree.ElementTree as ET

ANDROID = 'http://schemas.android.com/apk/res/android'
ET.register_namespace('android', ANDROID)
APP_ID = 'dev.layali.tv'
A = '{' + ANDROID + '}'
TOP_LEVEL = ('uses-permission', 'uses-feature', 'queries')
SKIP_PROVIDER = 'com.google.mlkit.common.internal.MlKitInitProvider'


def aname(el):
    return el.get(A + 'name')


def substitute(el):
    for node in el.iter():
        for k, v in list(node.attrib.items()):
            if '${applicationId}' in v:
                node.set(k, v.replace('${applicationId}', APP_ID))


def child_key(el):
    return (el.tag, aname(el), el.get(A + 'value'))


def read_version(path):
    """(versionCode, versionName) from version.properties, or (None, None)."""
    code = name = None
    if path and os.path.isfile(path):
        with open(path, encoding='utf-8') as fh:
            for line in fh:
                line = line.strip()
                if not line or line.startswith('#') or '=' not in line:
                    continue
                k, v = line.split('=', 1)
                k, v = k.strip(), v.strip()
                if k == 'versionCode':
                    code = v
                elif k == 'versionName':
                    name = v
    return code, name


def main():
    if len(sys.argv) < 4:
        print(__doc__)
        return 2
    app_manifest_path, aar_dir, out_path = sys.argv[1], sys.argv[2], sys.argv[3]
    version_path = sys.argv[4] if len(sys.argv) > 4 else None

    app_tree = ET.parse(app_manifest_path)
    app_root = app_tree.getroot()
    app_el = app_root.find('application')
    if app_el is None:
        print('manifest merge: FAIL no <application> in %s' % app_manifest_path)
        return 1

    # 1) identity
    app_root.set('package', APP_ID)
    vcode, vname = read_version(version_path)
    if vcode:
        app_root.set(A + 'versionCode', vcode)
    if vname:
        app_root.set(A + 'versionName', vname)

    # 2) index existing application children and top-level elements
    existing = {}
    for el in list(app_el):
        if aname(el):
            existing[(el.tag, aname(el))] = el

    top_seen = set()
    for el in list(app_root):
        if el.tag in TOP_LEVEL:
            top_seen.add((el.tag, aname(el), ET.tostring(el, encoding='unicode')))

    added = merged_children = perms = feats = queries = skipped = 0
    for name in sorted(os.listdir(aar_dir)):
        man = os.path.join(aar_dir, name, 'AndroidManifest.xml')
        if not os.path.isfile(man):
            continue
        try:
            tree = ET.parse(man)
        except Exception as e:
            # Never skip silently: a dropped library manifest can remove
            # components/permissions and only fail at runtime on the TV.
            print('manifest merge: FAIL unparseable %s (%s)' % (man, e))
            return 1
        lib_root = tree.getroot()

        # 3) top-level elements first
        for child in list(lib_root):
            if child.tag not in TOP_LEVEL:
                if child.tag != 'application':
                    print('manifest merge: WARNING top-level <%s> from %s not merged'
                          % (child.tag, name))
                continue
            key = (child.tag, aname(child), ET.tostring(child, encoding='unicode'))
            if key in top_seen:
                continue
            top_seen.add(key)
            app_root.append(child)
            if child.tag == 'uses-permission':
                perms += 1
            elif child.tag == 'uses-feature':
                feats += 1
            else:
                queries += 1

        lib_app = lib_root.find('application')
        if lib_app is None:
            continue
        for child in list(lib_app):
            if child.tag == 'provider' and aname(child) == SKIP_PROVIDER:
                skipped += 1
                print('manifest merge: skip MlKitInitProvider from %s (manual pipeline)' % name)
                continue
            substitute(child)
            key = (child.tag, aname(child))
            if aname(child) and key in existing:
                target = existing[key]
                have = {child_key(c) for c in list(target)}
                for grand in list(child):
                    gk = child_key(grand)
                    if gk not in have:
                        target.append(grand)
                        have.add(gk)
                        merged_children += 1
                continue
            if aname(child):
                existing[key] = child
            app_el.append(child)
            added += 1

    app_tree.write(out_path, encoding='utf-8', xml_declaration=True)
    print('manifest merge: version %s (%s), components +%d (meta +%d), '
          'permissions +%d, features +%d, queries +%d, providers skipped %d'
          % (vname or '?', vcode or '?', added, merged_children, perms, feats,
             queries, skipped))
    return 0


if __name__ == '__main__':
    sys.exit(main())
