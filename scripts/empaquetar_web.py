"""Compila el complemento web y prepara el paquete y el catálogo que lee Jellyfin.
Uso: python empaquetar_web.py <dotnet> "qué cambia". Antes, subir <Version> en web/Vidazmo.Web.csproj."""
import datetime
import hashlib
import json
import re
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

R = Path(__file__).resolve().parent.parent
P = R / "web/publicado"
P.mkdir(exist_ok=True)
proyecto = (R / "web/Vidazmo.Web.csproj").read_text(encoding="utf8")
version = re.search(r"<Version>(.*?)</Version>", proyecto)[1]
abi = re.search(r'Jellyfin\.Controller" Version="(.*?)"', proyecto)[1] + ".0"
catalogo = P / "manifest.json"
datos = json.loads(catalogo.read_text(encoding="utf8")) if catalogo.exists() else [{
    "guid": "5a0c9b1e-6d0b-4c55-9f5e-1d2a7c0e38b4",
    "name": "Vidazmo",
    "description": "Logos, subtítulos, Chromecast y papelera de Vidazmo en la web de Jellyfin. No oficial.",
    "overview": "Logos, subtítulos, Chromecast y papelera de Vidazmo en la web",
    "owner": "jayo38",
    "category": "General",
    "imageUrl": "https://raw.githubusercontent.com/jayo38/vidazmo/main/web/publicado/logo.png",
    "versions": [],
}]
versiones = datos[0]["versions"]
if any(v["version"] == version for v in versiones):
    sys.exit(f"La versión {version} ya está publicada: sube <Version>")
with tempfile.TemporaryDirectory() as t:
    subprocess.run([sys.argv[1], "build", str(R / "web"), "-c", "Release", "-p:DebugType=none", "-t:Rebuild", "-o", t], check=True)
    destino = P / f"vidazmo-web_{version}.zip"
    with zipfile.ZipFile(destino, "w", zipfile.ZIP_DEFLATED) as z:
        z.write(Path(t) / "Vidazmo.Web.dll", "Vidazmo.Web.dll")
versiones.insert(0, {
    "version": version,
    "changelog": sys.argv[2],
    "targetAbi": abi,
    "sourceUrl": f"https://raw.githubusercontent.com/jayo38/vidazmo/main/web/publicado/{destino.name}",
    "checksum": hashlib.md5(destino.read_bytes()).hexdigest(),
    "timestamp": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
})
catalogo.write_text(json.dumps(datos, ensure_ascii=False, indent=2) + "\n", encoding="utf8", newline="\n")
