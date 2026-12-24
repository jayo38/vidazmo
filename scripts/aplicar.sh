#!/usr/bin/env bash
# Descarga jellyfin-android oficial, aplica los parches y añade los archivos propios.
# Uso: scripts/aplicar.sh <carpeta nueva> [versión]   (por defecto, la de UPSTREAM)
set -euo pipefail
raiz=$(cd "$(dirname "$0")/.." && pwd)
destino=${1:?Falta la carpeta de destino}
version=${2:-$(tr -d '[:space:]' < "$raiz/UPSTREAM")}
origen=${ORIGEN:-https://github.com/jellyfin/jellyfin-android.git}

[ ! -e "$destino" ] || { echo "Ya existe: $destino" >&2; exit 1; }
git -c core.autocrlf=false -c advice.detachedHead=false clone --quiet --config core.autocrlf=false --branch "$version" "$origen" "$destino"
git -C "$destino" -c user.name=vidazmo -c user.email=vidazmo@users.noreply.github.com \
    am -3 "$raiz"/patches/android/*.patch
cp -r "$raiz/extra/android/." "$destino/"
# Los textos que se ven en la app, en todos los idiomas
sed -i 's/Jellyfin/Vidazmo/g' "$destino"/app/src/main/res/values*/strings.xml
echo "Vidazmo preparado sobre jellyfin-android $version en $destino"
