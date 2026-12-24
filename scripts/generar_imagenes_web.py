"""Genera las imágenes que sustituyen a las de Jellyfin en la web. Requiere Pillow."""
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

R = Path(__file__).resolve().parent.parent
D = R / "web/imagenes"
logo = Image.open(R / "marca/logo.png").convert("RGBA")
frente = Image.open(R / "marca/logo-android-frente.png").convert("RGBA")
dz = frente.crop(frente.getchannel("A").point(lambda v: 255 if v > 200 else 0).getbbox())

def cuadrada(t, fondo=None):
    c = Image.new("RGBA", (t, t), fondo or (0, 0, 0, 0))
    i = dz.copy()
    i.thumbnail((int(t * .9), int(t * .9)), Image.LANCZOS)
    c.alpha_composite(i, ((t - i.width) // 2, (t - i.height) // 2))
    return c

cuadrada(536).save(D / "icon-transparent.png", optimize=True)
logo.resize((440, 440), Image.LANCZOS).save(D / "notificationicon.png", optimize=True)
for n, t in {"touchicon": 180, "touchicon72": 72, "touchicon114": 114, "touchicon144": 144, "touchicon512": 512}.items():
    logo.resize((t, t), Image.LANCZOS).save(D / f"{n}.png", optimize=True)
logo.resize((64, 64), Image.LANCZOS).save(D / "favicon.ico", sizes=[(16, 16), (32, 32), (48, 48), (64, 64)])
f = ImageFont.truetype("seguisb.ttf", 215)
for n, color in {"banner-light": "white", "banner-dark": "#1b1726"}.items():
    c = Image.new("RGBA", (1302, 378), (0, 0, 0, 0))
    i = dz.copy()
    i.thumbnail((370, 300), Image.LANCZOS)
    c.alpha_composite(i, (10, (378 - i.height) // 2))
    ImageDraw.Draw(c).text((10 + i.width + 50, 189), "Vidazmo", font=f, fill=color, anchor="lm")
    c.save(D / f"{n}.png", optimize=True)
