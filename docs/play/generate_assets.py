#!/usr/bin/env python3
"""Layali TV — clean Play assets generator.

All artwork is drawn here from scratch (black #050505 / gold #D6A52C,
Almarai from the app's own assets). No channel/team logos, no third-party
posters: every title/channel shown is fictional demo content and each
screenshot carries a visible DEMO label. Re-run: python3 generate_assets.py
"""
import math, os, random
from PIL import Image, ImageDraw, ImageFont, ImageFilter

ROOT = os.path.dirname(os.path.abspath(__file__))
FONTS = os.path.join(ROOT, "..", "..", "app", "src", "main", "assets", "fonts")
BG = (5, 5, 5); GOLD = (214, 165, 44); GOLD_D = (138, 106, 31)
TEXT = (245, 241, 230); MUTED = (168, 162, 158); DIV = (42, 37, 25)
S = 2  # supersample

def font(name, size):
    return ImageFont.truetype(os.path.join(FONTS, name), int(size * S))

def canvas(w, h, color=BG):
    return Image.new("RGB", (w * S, h * S), color)

def save(img, path):
    out = img.resize((img.width // S, img.height // S), Image.LANCZOS)
    out.save(os.path.join(ROOT, path), optimize=True)
    print(path, out.size)

def text(d, xy, s, f, fill=TEXT, anchor="mm"):
    ar = any("\u0600" <= c <= "\u06ff" for c in s)
    d.text((xy[0] * S, xy[1] * S), s, font=f, fill=fill, anchor=anchor,
           direction="rtl" if ar else "ltr", language="ar" if ar else "en")

def rrect(d, box, r, **kw):
    d.rounded_rectangle([v * S for v in box], radius=r * S, **kw)

def stars(d, w, h, n=90, seed=7, ymax=1.0):
    rnd = random.Random(seed)
    for _ in range(n):
        x, y = rnd.uniform(0, w), rnd.uniform(0, h * ymax)
        r = rnd.uniform(0.6, 1.8)
        c = rnd.choice([(214, 165, 44), (245, 241, 230), (160, 140, 90)])
        d.ellipse([(x - r) * S, (y - r) * S, (x + r) * S, (y + r) * S], fill=c)

def crescent(img, cx, cy, r, play=True):
    """Gold crescent (circle minus offset circle) + play triangle."""
    d = ImageDraw.Draw(img)
    mask = Image.new("L", img.size, 0)
    md = ImageDraw.Draw(mask)
    md.ellipse([(cx - r) * S, (cy - r) * S, (cx + r) * S, (cy + r) * S], fill=255)
    ox, oy, orr = cx + r * 0.42, cy - r * 0.18, r * 0.86
    md.ellipse([(ox - orr) * S, (oy - orr) * S, (ox + orr) * S, (oy + orr) * S], fill=0)
    gold = Image.new("RGB", img.size, GOLD)
    # vertical sheen
    grad = Image.linear_gradient("L").resize((1, img.height)).resize(img.size)
    sheen = Image.new("RGB", img.size, (245, 205, 110))
    gold = Image.composite(sheen, gold, grad.point(lambda v: int(v * 0.45)))
    img.paste(gold, (0, 0), mask)
    d = ImageDraw.Draw(img)
    # thin inner ring arc
    d.arc([(cx - r * 0.78) * S, (cy - r * 0.78) * S,
           (cx + r * 0.78) * S, (cy + r * 0.78) * S],
          start=95, end=320, fill=GOLD_D, width=max(2, int(r * 0.02 * S)))
    if play:
        pr = r * 0.34
        px, py = cx + r * 0.10, cy
        d.polygon([(px - pr * 0.72) * S, (py - pr) * S,
                   (px - pr * 0.72) * S, (py + pr) * S,
                   (px + pr * 0.95) * S, py * S], fill=(240, 195, 90))
    return img

def gradient_scene(w, h, top, bottom):
    img = Image.new("RGB", (w * S, h * S), top)
    grad = Image.linear_gradient("L").resize((1, h * S)).resize((w * S, h * S))
    img = Image.composite(Image.new("RGB", img.size, bottom), img, grad)
    return img

def dunes(d, w, h, base, color, amp=26, seed=3):
    rnd = random.Random(seed)
    pts = []
    for x in range(0, w + 21, 20):
        y = base + math.sin(x / w * math.pi * 2.2 + seed) * amp + rnd.uniform(-4, 4)
        pts.append((x * S, y * S))
    pts += [(w * S, h * S), (0, h * S)]
    d.polygon(pts, fill=color)

def poster(w, h, kind, seed=1):
    """Original abstract poster art, no faces/logos/text."""
    palettes = {
        "desert": ((24, 16, 6), (92, 58, 18)), "sea": ((4, 18, 30), (10, 60, 84)),
        "night": ((6, 6, 22), (34, 28, 74)), "oasis": ((5, 26, 18), (16, 74, 52)),
        "mount": ((18, 14, 26), (74, 58, 92)), "dawn": ((40, 16, 10), (150, 76, 30)),
    }
    top, bot = palettes[kind]
    img = gradient_scene(w, h, top, bot)
    d = ImageDraw.Draw(img)
    stars(d, w, h, 46, seed, ymax=0.6)
    # moon / sun
    mx, my, mr = w * 0.68, h * 0.26, min(w, h) * 0.17
    d.ellipse([(mx - mr) * S, (my - mr) * S, (mx + mr) * S, (my + mr) * S],
              fill=(240, 205, 120))
    if kind in ("desert", "dawn", "oasis"):
        dunes(d, w, h, h * 0.66, tuple(int(c * 0.55) for c in bot), h * 0.05, seed)
        dunes(d, w, h, h * 0.80, tuple(int(c * 0.32) for c in bot), h * 0.04, seed + 5)
    elif kind == "sea":
        for i in range(5):
            y = h * (0.58 + i * 0.085)
            pts = [(x * S, (y + math.sin(x / w * 9 + i) * h * 0.012) * S)
                   for x in range(0, w + 11, 10)]
            d.line(pts, fill=(120, 190, 215), width=max(2, int(h * 0.006 * S)))
    elif kind == "mount":
        d.polygon([(0, h * S), (w * 0.42 * S, h * 0.38 * S), (w * 0.72 * S, h * S)],
                  fill=tuple(int(c * 0.5) for c in bot))
        d.polygon([(w * 0.34 * S, h * S), (w * 0.78 * S, h * 0.46 * S), (w * S, h * S)],
                  fill=tuple(int(c * 0.34) for c in bot))
    else:  # night city arches
        for i, x in enumerate(range(int(w * 0.08), int(w * 0.92), int(w * 0.17))):
            bh = h * (0.30 + (i % 3) * 0.09)
            rrect(d, (x, h - bh, x + w * 0.11, h), 6, fill=(10, 9, 20))
            d.ellipse([(x + w * 0.03) * S, (h - bh + h * 0.05) * S,
                       (x + w * 0.08) * S, (h - bh + h * 0.11) * S], fill=GOLD)
    # gold baseline accent
    d.rectangle([0, (h - 4) * S, w * S, h * S], fill=GOLD)
    return img

def paste_rounded(base, art, x, y, w, h, r=14):
    art = art.resize((w * S, h * S), Image.LANCZOS)
    mask = Image.new("L", art.size, 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, art.width, art.height],
                                           radius=r * S, fill=255)
    base.paste(art, (int(x * S), int(y * S)), mask)

def demo_chip(d, w, y=18):
    # top-left (RTL end side) so it never collides with the page title
    label = "محتوى تجريبي أصلي · DEMO"
    f = font("almarai_bold.ttf", 21 if w > 1200 else 19)
    tw = d.textlength(label, font=f) / S
    rrect(d, (24, y, 24 + tw + 28, y + 38), 19, fill=(20, 17, 10), outline=GOLD, width=2 * S)
    text(d, (38, y + 20), label, f, GOLD, anchor="lm")

TITLES = [("مدينة الرمال", "desert"), ("بحر الصمت", "sea"), ("ليلة القمر", "night"),
          ("وادي النجوم", "mount"), ("ظل النخيل", "oasis"), ("فجر الأطلس", "dawn"),
          ("حارس الواحة", "oasis"), ("طريق الحرير", "desert")]

def poster_row(img, x_right, y, pw, ph, count, start=0, gap=22, title_size=21):
    d = ImageDraw.Draw(img)
    for i in range(count):
        title, kind = TITLES[(start + i) % len(TITLES)]
        x = x_right - (i + 1) * pw - i * gap
        paste_rounded(img, poster(pw, ph, kind, seed=start + i + 2), x, y, pw, ph)
        d = ImageDraw.Draw(img)
        text(d, (x + pw, y + ph + title_size * 0.95), title,
             font("almarai_bold.ttf", title_size), TEXT, anchor="rm")

# ---------------------------------------------------------------- icon / banners
def make_icon():
    img = canvas(512, 512)
    d = ImageDraw.Draw(img); stars(d, 512, 512, 70, 11)
    crescent(img, 256, 256, 178)
    save(img, "icon-512.png")

def make_feature():
    img = gradient_scene(1024, 500, (10, 8, 4), BG)
    d = ImageDraw.Draw(img); stars(d, 1024, 500, 110, 5, ymax=0.8)
    dunes(d, 1024, 500, 452, (26, 19, 8), 16, 4)
    crescent(img, 252, 238, 148)
    d = ImageDraw.Draw(img)
    text(d, (948, 168), "ليالي TV", font("almarai_bold.ttf", 96), GOLD, anchor="rm")
    text(d, (948, 262), "مشغّل IPTV — مصادرك أنت", font("almarai_bold.ttf", 40), TEXT, anchor="rm")
    text(d, (948, 322), "Your sources. Your player.", font("almarai_regular.ttf", 32), MUTED, anchor="rm")
    text(d, (948, 392), "للهاتف و Android TV", font("almarai_regular.ttf", 28), MUTED, anchor="rm")
    save(img, "feature-graphic-1024x500.png")

def make_tv_banner():
    img = gradient_scene(1280, 720, (12, 9, 4), BG)
    d = ImageDraw.Draw(img); stars(d, 1280, 720, 150, 9, ymax=0.75)
    dunes(d, 1280, 720, 648, (28, 20, 8), 22, 6)
    dunes(d, 1280, 720, 690, (16, 11, 5), 16, 8)
    crescent(img, 640, 252, 150)
    d = ImageDraw.Draw(img)
    text(d, (640, 486), "ليالي TV", font("almarai_bold.ttf", 92), GOLD)
    text(d, (640, 576), "مشغّل IPTV — مصادرك أنت · Your sources. Your player.",
         font("almarai_regular.ttf", 34), TEXT)
    save(img, "tv-banner-1280x720.png")

# ---------------------------------------------------------------- TV screenshots 1920x1080
def tv_base(title, nav):
    img = gradient_scene(1920, 1080, (12, 10, 6), BG)
    d = ImageDraw.Draw(img); stars(d, 1920, 1080, 80, 13, ymax=0.5)
    # right rail (RTL start side)
    items = ["الرئيسية", "البث المباشر", "أفلام", "مسلسلات", "مصادري", "الإعدادات"]
    for i, it in enumerate(items):
        y = 210 + i * 104
        sel = it == nav
        if sel:
            rrect(d, (1560, y - 38, 1868, y + 38), 38, fill=(34, 27, 12), outline=GOLD, width=2 * S)
        text(d, (1836, y), it, font("almarai_bold.ttf", 34), GOLD if sel else MUTED, anchor="rm")
    crescent(img, 1714, 108, 46)
    d = ImageDraw.Draw(img)
    text(d, (1496, 108), title, font("almarai_bold.ttf", 54), GOLD, anchor="rm")
    demo_chip(d, 1480, 78)
    return img

def tv_home():
    img = tv_base("الرئيسية", "الرئيسية")
    # hero scene
    hero = gradient_scene(1400, 560, (30, 20, 8), (8, 6, 4))
    hd = ImageDraw.Draw(hero); stars(hd, 1400, 560, 90, 21, ymax=0.7)
    dunes(hd, 1400, 560, 430, (70, 46, 16), 34, 2)
    dunes(hd, 1400, 560, 500, (38, 25, 9), 26, 7)
    crescent(hero, 1150, 150, 84, play=False)
    paste_rounded(img, hero, 64, 190, 1400, 560, r=22)
    d = ImageDraw.Draw(img)
    text(d, (1404, 520), "مدينة الرمال", font("almarai_bold.ttf", 72), TEXT, anchor="rm")
    text(d, (1404, 600), "من مصدرك أنت — بلا محتوى مدمج", font("almarai_regular.ttf", 32), (225, 218, 200), anchor="rm")
    rrect(d, (1150, 648, 1404, 716), 34, fill=GOLD)
    text(d, (1277, 683), "▶  تشغيل", font("almarai_bold.ttf", 34), (42, 30, 0))
    text(d, (1464, 806), "أكمل المشاهدة", font("almarai_bold.ttf", 38), TEXT, anchor="rm")
    poster_row(img, 1464, 848, 196, 168, 6, start=1, gap=24, title_size=22)
    save(img, "screenshots/tv-01-home.png")

def tv_live():
    img = tv_base("البث المباشر", "البث المباشر")
    # preview pane (left in RTL flow end)
    prev = gradient_scene(760, 520, (6, 20, 34), (4, 8, 14))
    pd = ImageDraw.Draw(prev); stars(pd, 760, 520, 60, 31, ymax=0.6)
    for i in range(4):
        y = 330 + i * 44
        pts = [(x * S, (y + math.sin(x / 760 * 8 + i) * 7) * S) for x in range(0, 761, 10)]
        pd.line(pts, fill=(120, 190, 215), width=3 * S)
    paste_rounded(img, prev, 64, 200, 760, 520, r=20)
    d = ImageDraw.Draw(img)
    text(d, (788, 668), "قناة تجريبية 101", font("almarai_bold.ttf", 40), TEXT, anchor="rm")
    text(d, (788, 724), "الآن: برنامج تجريبي · التالي: نشرة تجريبية",
         font("almarai_regular.ttf", 28), MUTED, anchor="rm")
    cats = ["الكل", "أخبار", "رياضة", "أفلام"]
    x = 1464
    for i, c in enumerate(cats):
        wch = 128 if len(c) < 5 else 148
        rrect(d, (x - wch, 196, x, 262), 33,
              fill=(34, 27, 12) if i == 0 else None,
              outline=GOLD if i == 0 else DIV, width=2 * S)
        text(d, (x - wch / 2, 230), c, font("almarai_bold.ttf", 30), GOLD if i == 0 else MUTED)
        x -= wch + 18
    for i in range(6):
        y = 330 + i * 112
        sel = i == 0
        if sel:
            rrect(d, (880, y - 46, 1464, y + 46), 18, fill=(34, 27, 12), outline=GOLD, width=2 * S)
        text(d, (1428, y), f"{101 + i}", font("almarai_bold.ttf", 32), GOLD if sel else MUTED, anchor="rm")
        text(d, (1330, y), f"قناة تجريبية {101 + i}", font("almarai_bold.ttf", 34),
             TEXT if sel else MUTED, anchor="rm")
        text(d, (912, y), "برنامج تجريبي", font("almarai_regular.ttf", 26), MUTED, anchor="lm")
    save(img, "screenshots/tv-02-live.png")

def tv_movies():
    img = tv_base("أفلام", "أفلام")
    d = ImageDraw.Draw(img)
    text(d, (1464, 196), "من مكتبة مصدرك", font("almarai_regular.ttf", 30), MUTED, anchor="rm")
    poster_row(img, 1464, 250, 300, 450, 4, start=0, gap=34, title_size=30)
    poster_row(img, 1464, 796, 300, 196, 4, start=4, gap=34, title_size=24)
    save(img, "screenshots/tv-03-movies.png")

def tv_sources():
    img = tv_base("مصادري", "مصادري")
    d = ImageDraw.Draw(img)
    text(d, (1464, 220), "أضف مصدرك أنت — لا قنوات ولا اشتراكات داخل التطبيق",
         font("almarai_bold.ttf", 36), TEXT, anchor="rm")
    kinds = [("M3U", "رابط قائمة"), ("Xtream", "خادم + حسابك"),
             ("Stalker", "بوابة + MAC"), ("Stremio", "إضافة تختارها")]
    for i, (k, sub) in enumerate(kinds):
        x = 1464 - (i + 1) * 330 - i * 24
        rrect(d, (x, 300, x + 330, 540), 22, outline=DIV, width=2 * S)
        if i == 0:
            rrect(d, (x, 300, x + 330, 540), 22, outline=GOLD, width=3 * S)
        text(d, (x + 165, 392), k, font("almarai_bold.ttf", 52), GOLD if i == 0 else TEXT)
        text(d, (x + 165, 462), sub, font("almarai_regular.ttf", 30), MUTED)
    rows = [("مصدري التجريبي", "متصل · بياناته على جهازك"),
            ("حساب المزامنة (اختياري)", "غير مرتبط — المشاهدة بلا حساب"),
            ("فلتر +18", "مفعّل افتراضيًا"),
            ("حذف الحساب والبيانات", "من داخل التطبيق")]
    for i, (a, b) in enumerate(rows):
        y = 650 + i * 104
        text(d, (1464, y), a, font("almarai_bold.ttf", 34), TEXT, anchor="rm")
        text(d, (700, y), b, font("almarai_regular.ttf", 28), MUTED, anchor="rm")
        d.line([(64 * S, (y + 48) * S), (1464 * S, (y + 48) * S)], fill=DIV, width=2 * S)
    save(img, "screenshots/tv-04-sources-account.png")

# ---------------------------------------------------------------- phone screenshots 1080x1920
def phone_base(title, nav):
    img = gradient_scene(1080, 1920, (12, 10, 6), BG)
    d = ImageDraw.Draw(img); stars(d, 1080, 1920, 70, 17, ymax=0.35)
    crescent(img, 958, 104, 44)
    d = ImageDraw.Draw(img)
    text(d, (884, 104), title, font("almarai_bold.ttf", 52), GOLD, anchor="rm")
    demo_chip(d, 700, 82)
    # bottom nav (RTL: home at right)
    d.rectangle([0, 1760 * S, 1080 * S, 1920 * S], fill=(10, 9, 7))
    items = ["الرئيسية", "البث", "أفلام", "مسلسلات", "حسابي"]
    for i, it in enumerate(items):
        cx = 972 - i * 216
        sel = it == nav
        d.ellipse([(cx - 13) * S, 1806 * S, (cx + 13) * S, 1832 * S],
                  fill=GOLD if sel else MUTED)
        text(d, (cx, 1880), it, font("almarai_bold.ttf", 30), GOLD if sel else MUTED)
    return img

def phone_home():
    img = phone_base("ليالي TV", "الرئيسية")
    hero = gradient_scene(952, 640, (30, 20, 8), (8, 6, 4))
    hd = ImageDraw.Draw(hero); stars(hd, 952, 640, 80, 23, ymax=0.7)
    dunes(hd, 952, 640, 500, (70, 46, 16), 30, 2)
    dunes(hd, 952, 640, 580, (38, 25, 9), 22, 7)
    crescent(hero, 760, 160, 78, play=False)
    paste_rounded(img, hero, 64, 190, 952, 640, r=24)
    d = ImageDraw.Draw(img)
    text(d, (968, 640), "مدينة الرمال", font("almarai_bold.ttf", 66), TEXT, anchor="rm")
    text(d, (968, 716), "من مصدرك أنت", font("almarai_regular.ttf", 34), (225, 218, 200), anchor="rm")
    rrect(d, (700, 756, 968, 830), 37, fill=GOLD)
    text(d, (834, 794), "▶  تشغيل", font("almarai_bold.ttf", 36), (42, 30, 0))
    text(d, (1016, 930), "أكمل المشاهدة", font("almarai_bold.ttf", 40), TEXT, anchor="rm")
    poster_row(img, 1016, 982, 300, 450, 3, start=1, gap=26, title_size=30)
    text(d, (1016, 1540), "ترند من مصدرك", font("almarai_bold.ttf", 40), TEXT, anchor="rm")
    poster_row(img, 1016, 1586, 300, 118, 3, start=4, gap=26, title_size=24)
    save(img, "screenshots/phone-01-home.png")

def phone_live():
    img = phone_base("البث المباشر", "البث")
    prev = gradient_scene(952, 540, (6, 20, 34), (4, 8, 14))
    pd = ImageDraw.Draw(prev); stars(pd, 952, 540, 60, 37, ymax=0.6)
    for i in range(4):
        y = 360 + i * 42
        pts = [(x * S, (y + math.sin(x / 952 * 8 + i) * 7) * S) for x in range(0, 953, 10)]
        pd.line(pts, fill=(120, 190, 215), width=3 * S)
    paste_rounded(img, prev, 64, 190, 952, 540, r=22)
    d = ImageDraw.Draw(img)
    text(d, (968, 790), "قناة تجريبية 101", font("almarai_bold.ttf", 44), TEXT, anchor="rm")
    text(d, (968, 852), "الآن: برنامج تجريبي · التالي: نشرة تجريبية",
         font("almarai_regular.ttf", 30), MUTED, anchor="rm")
    for i in range(6):
        y = 980 + i * 122
        sel = i == 0
        if sel:
            rrect(d, (64, y - 52, 1016, y + 52), 20, fill=(34, 27, 12), outline=GOLD, width=2 * S)
        text(d, (968, y), f"{101 + i}", font("almarai_bold.ttf", 34), GOLD if sel else MUTED, anchor="rm")
        text(d, (850, y), f"قناة تجريبية {101 + i}", font("almarai_bold.ttf", 38),
             TEXT if sel else MUTED, anchor="rm")
        text(d, (110, y), "تجريبي", font("almarai_regular.ttf", 28), MUTED, anchor="lm")
    save(img, "screenshots/phone-02-live.png")

def phone_movies():
    img = phone_base("أفلام", "أفلام")
    d = ImageDraw.Draw(img)
    text(d, (1016, 212), "من مكتبة مصدرك — عناوين تجريبية هنا",
         font("almarai_regular.ttf", 32), MUTED, anchor="rm")
    poster_row(img, 1016, 268, 300, 450, 3, start=0, gap=26, title_size=30)
    poster_row(img, 1016, 830, 300, 450, 3, start=3, gap=26, title_size=30)
    poster_row(img, 1016, 1392, 300, 300, 3, start=6, gap=26, title_size=26)
    save(img, "screenshots/phone-03-movies.png")

def phone_account():
    img = phone_base("حسابي", "حسابي")
    d = ImageDraw.Draw(img)
    rows = [("مصادري", "M3U · Xtream · Stalker · Stremio"),
            ("مصدري التجريبي", "متصل · على جهازك فقط"),
            ("حساب المزامنة", "اختياري — بلا حساب تشاهد عادي"),
            ("الملفات الشخصية", "أطفال بـ PIN · فلتر +18 مفعّل"),
            ("التشخيصات", "مغلقة — لا تُرسل إلا بموافقتك"),
            ("حذف الحساب والبيانات", "من داخل التطبيق، في أي وقت")]
    for i, (a, b) in enumerate(rows):
        y = 330 + i * 210
        text(d, (1016, y), a, font("almarai_bold.ttf", 44), GOLD if i == 5 else TEXT, anchor="rm")
        text(d, (1016, y + 66), b, font("almarai_regular.ttf", 32), MUTED, anchor="rm")
        d.line([(64 * S, (y + 118) * S), (1016 * S, (y + 118) * S)], fill=DIV, width=2 * S)
    text(d, (540, 1660), "مشغّل فقط: لا قنوات ولا اشتراكات داخل التطبيق",
         font("almarai_bold.ttf", 34), GOLD)
    save(img, "screenshots/phone-04-account.png")

if __name__ == "__main__":
    make_icon(); make_feature(); make_tv_banner()
    tv_home(); tv_live(); tv_movies(); tv_sources()
    phone_home(); phone_live(); phone_movies(); phone_account()
