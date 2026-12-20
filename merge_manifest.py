#!/usr/bin/env python3
"""Merge <application> children from AAR manifests into the app manifest.

v2 fix: components with the same (tag, android:name) are MERGED, not skipped —
their children (meta-data etc.) are unioned in. This matters for ML Kit /
Firebase discovery services: several AARs each declare the same discovery
service class carrying a DIFFERENT registrar meta-data; dropping the later
elements silently removes those registrars and ML Kit fails at runtime.
"""
import os
import sys
import xml.etree.ElementTree as ET

ANDROID = 'http://schemas.android.com/apk/res/android'
ET.register_namespace('android', ANDROID)
APP_ID = 'dev.layali.tv'

app_manifest_path, aar_dir, out_path = sys.argv[1], sys.argv[2], sys.argv[3]

app_tree = ET.parse(app_manifest_path)
app_root = app_tree.getroot()
app_el = app_root.find('application')


def aname(el):
    return el.get(f'{{{ANDROID}}}name')


def substitute(el):
    for node in el.iter():
        for k, v in list(node.attrib.items()):
            if '${applicationId}' in v:
                node.set(k, v.replace('${applicationId}', APP_ID))


def child_key(el):
    return (el.tag, aname(el), el.get(f'{{{ANDROID}}}value'))


# index existing application children by (tag, name)
existing = {}
for el in list(app_el):
    if aname(el):
        existing[(el.tag, aname(el))] = el

added = 0
merged_children = 0
for name in sorted(os.listdir(aar_dir)):
    man = os.path.join(aar_dir, name, 'AndroidManifest.xml')
    if not os.path.isfile(man):
        continue
    try:
        tree = ET.parse(man)
    except Exception as e:
        print(f'skip unparseable {man}: {e}')
        continue
    lib_app = tree.getroot().find('application')
    if lib_app is None:
        continue
    for child in list(lib_app):
        # Manual-pipeline fix: ML Kit's auto-init provider runs at process start and
        # pulls GMS/Firebase classes the manual APK does not embed -> instant crash
        # on GMS-less devices (measured on IRIS Android TV). PlotTranslator already
        # initializes lazily and falls back to the original plot on any failure.
        if child.tag == 'provider' and aname(child) == 'com.google.mlkit.common.internal.MlKitInitProvider':
            print(f'skip MlKitInitProvider from {name} (manual pipeline)')
            continue
        substitute(child)
        key = (child.tag, aname(child))
        if aname(child) and key in existing:
            # same component already present: union its children (meta-data…)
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
print(f'manifest merge: added {added} components, merged {merged_children} children')
