# Vidazmo

Parche pequeño sobre la app oficial de [Jellyfin para Android](https://github.com/jellyfin/jellyfin-android). **No es una app oficial de Jellyfin** ni está respaldada por el proyecto Jellyfin.

## Qué cambia ahora
- Nombre, icono y logo propios.
- Identificador propio (`io.github.jayo38.vidazmo`), para poder tenerla instalada junto a la oficial.

Todo lo demás es la app oficial, versión indicada en [`UPSTREAM`](UPSTREAM).

## Previsto
Actualización automática cuando salga una versión oficial, abrir Descargas sin conexión, varias direcciones del servidor, calidad automática y un complemento para la web.

## Cómo está organizado
| Carpeta | Contenido |
|---|---|
| `patches/android/` | Cambios en archivos de Jellyfin (los mínimos) |
| `extra/android/` | Archivos nuevos que se añaden encima |
| `marca/` | Logos originales |
| `scripts/` | Preparar el código y generar los iconos |

## Compilar
Requiere JDK 21, el SDK de Android y Bash.
```sh
scripts/aplicar.sh trabajo/android
cd trabajo/android
./gradlew assembleProprietaryRelease
```
Para firmar la app, Gradle lee `KEYSTORE_FILE`, `KEYSTORE_PASSWORD`, `SIGNING_KEY_ALIAS` y `SIGNING_KEY_PASSWORD`.

## Licencia
GPL-2.0, igual que Jellyfin: ver [LICENSE.md](LICENSE.md). El código original es de los colaboradores de Jellyfin.
