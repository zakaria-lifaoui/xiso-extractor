from PIL import Image, ImageDraw, ImageFilter
import math

S = 1024  # supersample master

def master():
    img = Image.new('RGBA', (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)

    # rounded-square dark background
    pad = int(S * 0.04)
    r = int(S * 0.20)
    d.rounded_rectangle([pad, pad, S - pad, S - pad], radius=r, fill=(16, 20, 24, 255))
    d.rounded_rectangle([pad, pad, S - pad, S - pad], radius=r, outline=(42, 49, 56, 255), width=6)

    cx = cy = S // 2
    R = int(S * 0.335)  # disc radius

    # metallic disc: radial bands
    disc = Image.new('RGBA', (S, S), (0, 0, 0, 0))
    dd = ImageDraw.Draw(disc)
    bands = 64
    for i in range(bands, 0, -1):
        t = i / bands
        rr = int(R * t)
        # alternate subtle light/dark concentric rings like disc grooves
        base = 225 - int(35 * t)
        if i % 7 == 0:
            base -= 12
        dd.ellipse([cx - rr, cy - rr, cx + rr, cy + rr], fill=(base, base + 3, base + 8, 255))
    # faint green spectral sheen ring (Xbox hint)
    sheen = Image.new('RGBA', (S, S), (0, 0, 0, 0))
    sd = ImageDraw.Draw(sheen)
    sd.ellipse([cx - int(R*0.82), cy - int(R*0.82), cx + int(R*0.82), cy + int(R*0.82)],
               outline=(16, 124, 16, 110), width=int(S*0.018))
    sheen = sheen.filter(ImageFilter.GaussianBlur(10))
    disc = Image.alpha_composite(disc, sheen)
    # specular highlight wedge
    hl = Image.new('RGBA', (S, S), (0, 0, 0, 0))
    hd = ImageDraw.Draw(hl)
    hd.pieslice([cx - R, cy - R, cx + R, cy + R], start=200, end=275, fill=(255, 255, 255, 38))
    hl = hl.filter(ImageFilter.GaussianBlur(18))
    disc = Image.alpha_composite(disc, hl)
    # disc edge ring in Xbox green
    dd.ellipse([cx - R, cy - R, cx + R, cy + R], outline=(16, 124, 16, 255), width=int(S*0.012))
    # center hole
    hr = int(R * 0.22)
    dd.ellipse([cx - hr, cy - hr, cx + hr, cy + hr], fill=(16, 20, 24, 255))
    dd.ellipse([cx - hr, cy - hr, cx + hr, cy + hr], outline=(120, 128, 136, 255), width=6)
    dd.ellipse([cx - int(hr*0.55), cy - int(hr*0.55), cx + int(hr*0.55), cy + int(hr*0.55)],
               outline=(90, 96, 104, 255), width=4)
    img = Image.alpha_composite(img, disc)

    # green extract badge: circle with white down-arrow, bottom-right of disc
    br = int(S * 0.16)
    bx, by = cx + int(R * 0.72), cy + int(R * 0.72)
    bd = ImageDraw.Draw(img)
    bd.ellipse([bx - br - 10, by - br - 10, bx + br + 10, by + br + 10], fill=(16, 20, 24, 255))
    bd.ellipse([bx - br, by - br, bx + br, by + br], fill=(16, 124, 16, 255))
    aw = int(br * 0.62)
    ah = int(br * 0.72)
    t = int(br * 0.20)
    # arrow: shaft + head
    bd.rectangle([bx - t//2, by - ah, bx + t//2, by + ah//4], fill=(255, 255, 255, 255))
    bd.polygon([(bx - aw, by - ah//6), (bx + aw, by - ah//6), (bx, by + ah)], fill=(255, 255, 255, 255))
    return img

m = master()
sizes = {'mdpi': 48, 'hdpi': 72, 'xhdpi': 96, 'xxhdpi': 144, 'xxxhdpi': 192}
for dpi, px in sizes.items():
    out = m.resize((px, px), Image.LANCZOS)
    out.save(f'/tmp/xisoapp/res/mipmap-{dpi}/ic_launcher.png')
m.resize((512, 512), Image.LANCZOS).save('/tmp/xisoapp/icon_preview.png')
print('icons written')
