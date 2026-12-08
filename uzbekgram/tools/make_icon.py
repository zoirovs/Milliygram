"""Uzbekgram logotipi: bayroq ko'ki fonda oq suhbat pufagi, ichida yarim oy va 12 yulduz (bayroq motivi),
pastda yashil-qizil-oq chiziq. Natija: res/ ichiga adaptiv foreground + eski launcher PNG'lar."""
import math, os, sys
from PIL import Image, ImageDraw

BLUE = (0, 153, 181, 255)      # bayroq ko'ki #0099B5
GREEN = (30, 181, 58, 255)     # #1EB53A
RED = (206, 17, 38, 255)       # #CE1126
WHITE = (255, 255, 255, 255)
S = 4  # supersampling

def star(d, cx, cy, r, fill):
    pts = []
    for i in range(10):
        a = -math.pi / 2 + i * math.pi / 5
        rr = r if i % 2 == 0 else r * 0.42
        pts.append((cx + rr * math.cos(a), cy + rr * math.sin(a)))
    d.polygon(pts, fill=fill)

def foreground(size):
    """108dp adaptiv qatlam (xavfsiz zona markaziy 66dp)."""
    W = size * S
    im = Image.new("RGBA", (W, W), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    c = W / 2
    R = W * 0.255
    # suhbat pufagi (doira + pastki-chap dumcha)
    d.ellipse([c - R, c - R - W * 0.01, c + R, c + R - W * 0.01], fill=WHITE)
    d.polygon([(c - R * 0.80, c + R * 0.35), (c - R * 1.08, c + R * 1.08), (c - R * 0.20, c + R * 0.90)], fill=WHITE)
    # milliy girih naqshi: ikki kvadratdan sakkiz qirrali yulduz, ichida oq doira va ko'k nuqta
    gr = R * 0.56
    gx, gy = c, c - R * 0.10
    for rot in (0, math.pi / 4):
        pts = [(gx + gr * math.cos(rot + math.pi / 4 + k * math.pi / 2), gy + gr * math.sin(rot + math.pi / 4 + k * math.pi / 2)) for k in range(4)]
        d.polygon(pts, fill=BLUE)
    ir = gr * 0.52
    d.ellipse([gx - ir, gy - ir, gx + ir, gy + ir], fill=WHITE)
    for k in range(8):  # ichki gulbarglar
        a2 = k * math.pi / 4
        px, py = gx + ir * 0.62 * math.cos(a2), gy + ir * 0.62 * math.sin(a2)
        pr = ir * 0.16
        d.ellipse([px - pr, py - pr, px + pr, py + pr], fill=BLUE)
    cr = ir * 0.26
    d.ellipse([gx - cr, gy - cr, gx + cr, gy + cr], fill=GREEN)
    # pastda bayroq ranglaridagi ingichka chiziq: ko'k | qizil | yashil
    bw, bh, by = R * 1.10, R * 0.075, c + R * 0.66
    x0 = c - bw / 2
    for i, col in enumerate((BLUE, RED, GREEN)):
        d.rectangle([x0 + i * bw / 3, by, x0 + (i + 1) * bw / 3, by + bh], fill=col)
    return im.resize((size, size), Image.LANCZOS)

def legacy(size, round_):
    W = size * S
    im = Image.new("RGBA", (W, W), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    if round_:
        d.ellipse([0, 0, W - 1, W - 1], fill=BLUE)
    else:
        d.rounded_rectangle([0, 0, W - 1, W - 1], radius=W * 0.22, fill=BLUE)
    fg = foreground(int(size * 108 / 72)).resize((int(W * 108 / 72), int(W * 108 / 72)), Image.LANCZOS)
    off = (W - fg.width) // 2
    im.alpha_composite(fg, (off, off))
    return im.resize((size, size), Image.LANCZOS)

if __name__ == "__main__":
    out = sys.argv[1]
    dens = {"mdpi": 1, "hdpi": 1.5, "xhdpi": 2, "xxhdpi": 3, "xxxhdpi": 4}
    for k, m in dens.items():
        p = os.path.join(out, "mipmap-" + k); os.makedirs(p, exist_ok=True)
        foreground(int(108 * m)).save(os.path.join(p, "milliy_foreground.png"))
        legacy(int(48 * m), False).save(os.path.join(p, "ic_launcher.png"))
        legacy(int(48 * m), True).save(os.path.join(p, "ic_launcher_round.png"))
    legacy(512, False).save(os.path.join(out, "..", "play_icon_512.png"))
