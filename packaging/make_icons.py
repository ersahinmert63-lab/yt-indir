#!/usr/bin/env python3
"""YT İndir için modern macOS (.icns) ve Windows (.ico) uygulama ikonu üretir."""
import math
import subprocess
from pathlib import Path
from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parent
ICON_PNG = ROOT / "icon_1024.png"
ICONSET = ROOT / "AppIcon.iconset"
ICNS = ROOT / "AppIcon.icns"
ICO = ROOT / "app.ico"


def render_icon(size=1024):
    # Supersampled 2x canvas for razor-sharp antialiasing
    S = size * 2
    img = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    draw = ImageDraw.Draw(img)

    pad = int(S * 0.085)
    radius = int(S * 0.22)

    # Outer soft shadow mask base
    mask = Image.new("L", (S, S), 0)
    md = ImageDraw.Draw(mask)
    md.rounded_rectangle([pad, pad, S - pad, S - pad], radius=radius, fill=255)

    # Obsidian dark gradient background with warm coral-rose glow
    bg = Image.new("RGBA", (S, S), (11, 17, 32, 255))
    px = bg.load()
    cx, cy = S * 0.5, S * 0.34
    max_r = S * 0.62
    for y in range(0, S, 4):
        dy = y - cy
        t_v = y / S
        base_r = int(10 + 7 * t_v)
        base_g = int(15 + 4 * t_v)
        base_b = int(30 + 6 * t_v)
        for x in range(0, S, 4):
            dx = x - cx
            dist = math.sqrt(dx * dx + dy * dy) / max_r
            glow = max(0.0, 1.0 - dist)
            glow2 = glow * glow * 0.85
            r = min(255, int(base_r + 244 * glow2 * 0.34))
            g = min(255, int(base_g + 63 * glow2 * 0.22))
            b = min(255, int(base_b + 110 * glow2 * 0.28))
            for oy in range(min(4, S - y)):
                for ox in range(min(4, S - x)):
                    px[x + ox, y + oy] = (r, g, b, 255)

    img.paste(bg, (0, 0), mask)

    # Subtle inner glass ring border
    border = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    bd = ImageDraw.Draw(border)
    bd.rounded_rectangle(
        [pad + 6, pad + 6, S - pad - 6, S - pad - 6],
        radius=radius - 6,
        outline=(255, 255, 255, 42),
        width=max(4, int(S * 0.008)),
    )
    img = Image.alpha_composite(img, border)

    # Vibrant coral-rose circular badge behind download arrow
    badge = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    gd = ImageDraw.Draw(badge)
    br = int(S * 0.255)
    bcx, bcy = S // 2, int(S * 0.48)
    for step in range(br, 0, -4):
        frac = step / br
        rr = int(251 - 24 * frac)
        gg = int(113 - 55 * frac)
        bb = int(133 - 40 * frac)
        gd.ellipse([bcx - step, bcy - step, bcx + step, bcy + step], fill=(rr, gg, bb, 255))
    img = Image.alpha_composite(img, badge)

    # Crisp white downward download arrow
    sym = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    sd = ImageDraw.Draw(sym)
    sw = int(S * 0.056)
    top_y = int(S * 0.345)
    mid_y = int(S * 0.51)
    tip_y = int(S * 0.615)
    sd.rounded_rectangle([bcx - sw // 2, top_y, bcx + sw // 2, mid_y + 10], radius=sw // 2, fill=(255, 255, 255, 255))
    wing = int(S * 0.125)
    sd.polygon(
        [
            (bcx - wing, mid_y - int(S * 0.015)),
            (bcx + wing, mid_y - int(S * 0.015)),
            (bcx, tip_y),
        ],
        fill=(255, 255, 255, 255),
    )

    # Rounded base tray bar beneath the circle
    tray_w = int(S * 0.36)
    tray_h = int(S * 0.044)
    tray_y = int(S * 0.725)
    sd.rounded_rectangle(
        [bcx - tray_w // 2, tray_y, bcx + tray_w // 2, tray_y + tray_h],
        radius=tray_h // 2,
        fill=(248, 250, 252, 240),
    )

    img = Image.alpha_composite(img, sym)
    return img.resize((size, size), Image.Resampling.LANCZOS)


def main():
    img = render_icon(1024)
    img.save(ICON_PNG, "PNG")

    # Windows multi-resolution .ico
    img.save(
        ICO,
        format="ICO",
        sizes=[(16, 16), (32, 32), (48, 48), (64, 64), (128, 128), (256, 256)],
    )

    # macOS .iconset -> .icns
    ICONSET.mkdir(parents=True, exist_ok=True)
    sizes = [
        ("icon_16x16.png", 16),
        ("icon_16x16@2x.png", 32),
        ("icon_32x32.png", 32),
        ("icon_32x32@2x.png", 64),
        ("icon_128x128.png", 128),
        ("icon_128x128@2x.png", 256),
        ("icon_256x256.png", 256),
        ("icon_256x256@2x.png", 512),
        ("icon_512x512.png", 512),
        ("icon_512x512@2x.png", 1024),
    ]
    for name, sz in sizes:
        img.resize((sz, sz), Image.Resampling.LANCZOS).save(ICONSET / name, "PNG")

    subprocess.run(["iconutil", "-c", "icns", str(ICONSET), "-o", str(ICNS)], check=True)
    print(f"Created: {ICNS} and {ICO}")


if __name__ == "__main__":
    main()
