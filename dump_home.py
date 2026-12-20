import xml.etree.ElementTree as ET
t = ET.parse(r"D:\App\ITPV ELGOLEA\tv_ui.xml")
for i, n in enumerate(t.getroot().iter()):
    a = n.attrib
    print(i, a.get("class", "").split(".")[-1], repr(a.get("text", "")[:50]), a.get("bounds", ""), "F" if a.get("focused") == "true" else "", "click" if a.get("clickable") == "true" else "")
