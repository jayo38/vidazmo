"""Genera los PNG de la marca a partir de marca/. Requiere Pillow."""
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

R = Path(__file__).resolve().parent.parent
RES = R / "extra/android/app/src/proprietary/res"
logo = Image.open(R / "marca/logo.png").convert("RGBA")
frente = Image.open(R / "marca/logo-android-frente.png").convert("RGBA")

frente.resize((648, 648), Image.LANCZOS).save(RES / "drawable-nodpi/vidazmo_frente.png")

fondo = Image.new("RGBA", logo.size, "#0D0B14")
redondo = Image.alpha_composite(fondo, frente.crop((172, 172, 852, 852)).resize(logo.size, Image.LANCZOS))
mascara = Image.new("L", logo.size, 0)
ImageDraw.Draw(mascara).ellipse((0, 0, logo.width - 1, logo.height - 1), fill=255)
redondo.putalpha(mascara)
for d, t in {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}.items():
    c = RES / f"mipmap-{d}"
    c.mkdir(exist_ok=True)
    logo.resize((t, t), Image.LANCZOS).save(c / "ic_launcher.png")
    redondo.resize((t, t), Image.LANCZOS).save(c / "ic_launcher_round.png")

# Cabecera de la pantalla de conexión: 252x72 dp a 4x
c = Image.new("RGBA", (1008, 288), (0, 0, 0, 0))
f = ImageFont.truetype("seguisb.ttf", 150)
ancho = f.getlength("Vidazmo")
dz = frente.crop(frente.getchannel("A").point(lambda v: 255 if v > 200 else 0).getbbox())
dz.thumbnail((260, 230), Image.LANCZOS)
x = int((1008 - (dz.width + 36 + ancho)) / 2)
c.alpha_composite(dz, (x, (288 - dz.height) // 2))
ImageDraw.Draw(c).text((x + dz.width + 36, 144), "Vidazmo", font=f, fill="white", anchor="lm")
c.save(RES / "drawable/app_logo.png")

# Icono blanco de notificaciones, reproductor y pantalla de bloqueo.
# Jellyfin lo trae en estas densidades: hay que cubrirlas todas o saldría el suyo.
E = 4
m = Image.new("L", (512 * E, 512 * E), 0)
d = ImageDraw.Draw(m)
def caja(*v): return tuple(n * E for n in v)
def linea(*v): return [(x * E, y * E) for x, y in v]
d.rectangle(caja(226, 176, 424, 236), fill=255)
d.rectangle(caja(226, 372, 424, 432), fill=255)
d.polygon(linea((346, 176), (424, 176), (424, 214), (304, 432), (226, 432), (226, 394)), fill=255)
d.ellipse(caja(54, 64, 350, 360), fill=0)          # hueco entre la D y la Z
d.rectangle(caja(72, 64, 202, 360), fill=0)
d.pieslice(caja(70, 80, 334, 344), -90, 90, fill=255)
d.rectangle(caja(88, 80, 202, 344), fill=255)
d.pieslice(caja(132, 142, 272, 282), -90, 90, fill=0)
d.rectangle(caja(150, 142, 202, 282), fill=0)
m = m.crop(caja(64, 64, 448, 448))
for n, t in {"ldpi": 48, "mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}.items():
    c = RES / f"drawable-{n}"
    c.mkdir(exist_ok=True)
    i = Image.new("RGBA", (t, t), "white")
    i.putalpha(m.resize((t, t), Image.LANCZOS))
    i.save(c / "ic_notification.png")
