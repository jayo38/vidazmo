# Vidazmo

Parche pequeño sobre la app oficial de [Jellyfin para Android](https://github.com/jellyfin/jellyfin-android). **No es una app oficial de Jellyfin** ni está respaldada por el proyecto Jellyfin.

## Instalar
- **Android:** descarga el APK de [la última versión](https://github.com/jayo38/vidazmo/releases/latest). Desde la V3, la propia app avisa de las siguientes y las instala.
- **Web (navegador y app de escritorio oficial):** en el panel de Jellyfin 12.4 o posterior, *Complementos → Repositorios*, añade `https://raw.githubusercontent.com/jayo38/vidazmo/main/web/publicado/manifest.json`, instala **Vidazmo** y reinicia el servidor.

Las versiones son V1, V2, V3… y cada una indica en qué Jellyfin está basada.

## Qué cambia
**En Android**
- Nombre, icono y logos propios. Se puede tener junto a la oficial.
- Si el servidor no responde, abre Descargas y se reconecta sola.
- Hasta tres direcciones del mismo servidor (casa, Tailscale, pública) a la vista en Ajustes y en «Cambiar de servidor»: usa la primera que responda, sin volver a iniciar sesión. Nunca cambia a mitad de un vídeo.
- Descargas como biblioteca propia (en verde, películas y series separadas): calidad predeterminada configurable desde los 3 puntos (Baja ~0,8 GB/h, Media ~1,5 GB/h o Alta ~3 GB/h, siempre comprimida en MP4), autodescargas tipo Netflix (apagado de fábrica, solo Wi-Fi, tope configurable de 20 GB por defecto y borrado automático de lo ya visto sin tocar descargas manuales), botones Pausar/Reanudar/Reintentar, porcentaje y carpeta configurable (`Descargas/Vidazmo` de fábrica, y datos móviles permitidos de fábrica).
- Calidad automática: mide la conexión antes de empezar; si la red va justa empieza ya convertido y vuelve al original sin cortes; si el original se para, pasa a convertirlo.
- Si un vídeo no está en el servidor o no se puede abrir, cierra el reproductor y lo dice.
- Se actualiza sola desde este repositorio: descarga la versión nueva (con datos móviles también, salvo que se apague), comprueba el archivo y lo instala cuando no se está usando (Android 12 o más y con permiso para instalar; si no, pregunta). Se apaga en *Ajustes → Versión*.
- Subtítulos con sombra, tamaño «Grande» de fábrica (configurable), varias frases a la vez y respeto de las que van arriba.
- Pared de carteles del último servidor en la pantalla de dirección (si está activada en el servidor).
- Avisos periódicos en Android de solicitudes pendientes (solo administradores, cuando Solicitudes propias está activo): al tocar la notificación se abre directamente esa solicitud.

**En la web**
- Logos, nombre y los mismos subtítulos (más grandes de fábrica, respetando los ajustes si se usa Jellyfin Enhanced y ocultando su botón «al azar» de la cabecera). Los cambios se hacen al servir la página; si algo falla, se envía la original.
- Subtítulos en español para los usuarios que no hayan elegido idioma; si tenían el modo de fábrica, pasan a «Inteligente» (salen cuando el audio está en otro idioma). Se hace una vez por usuario y después se respeta lo que elija.
- Chromecast, sin instalar nada en la tele: al enviar un vídeo queda un reproductor pequeño abajo mientras se navega; al pulsarlo se abre un mando con barra de tiempo, volumen, audio y subtítulos. Avisa de que está conectando y espera a la tele en vez de empezar en el móvil; si ya se estaba viendo algo, el móvil para y la tele sigue por el mismo punto. «Conectar siempre a esta tele» la recuerda.
- Reproductor propio para la tele (`web/receptor/`), apagado de fábrica: botones en pantalla que se manejan con la cruceta del mando, encima del receptor oficial de Jellyfin. Para usarlo hay que registrar en Google Cast la dirección `https://tu-servidor/Vidazmo/Receptor/index.html` y poner el código que da en `ReceptorTele`.
- Pantallas al día: al marcar algo como visto, borrarlo o terminar un vídeo, el inicio cambia al momento. Deslizando hacia abajo (o recargando la página) se busca también contenido nuevo, como mucho una vez por minuto.
- Se actualiza solo a los pocos minutos de salir una versión, cuando nadie esté viendo nada. «Comprobar actualizaciones» en el panel lateral y en Administrador mira a la vez el complemento y la app, y mientras el servidor se reinicia se avisa en pantalla.
- Calidad automática en el Chromecast: si la conexión no da para el original, el servidor convierte y la tele sube y baja de calidad sola, también a mitad de vídeo y sin pararse. Al mejorar la conexión vuelve al original. Se quita con `CalidadEnTele` en `false`. Si el móvil llega por una dirección que la tele no alcanza (Tailscale), pon la de casa en `DireccionTele`.
- Calidad automática en la app oficial de Jellyfin para Android (en pruebas): si el servidor convierte, sube y baja sola; si el original se queda cargando, sigue convertido en el mismo punto. Se apaga en Panel de control → Complementos → Vidazmo.
- Panel lateral renovado al tocar el avatar o deslizar desde cualquier sitio: cambio de perfil con contraseña, accesos rápidos a Descargas y Solicitudes, lista minimalista por secciones (Configuración, Extras, Conexión) y «Cerrar sesión» abajo.
- Pared de carteles en el inicio de sesión y al cambiar de perfil: en *Administrador → Imágenes de la portada* se elige de qué bibliotecas salen (apagado de fábrica).
- Ficha de película y serie mejorada: botón Descargar a la vista (con progreso en la app y descarga de serie entera con confirmación), tráiler abajo y opción en Ajustes para ocultar el corazón de favoritos.
- Ajustes ordenados por categorías, con buscador, y se guardan solos. Usan las opciones de Jellyfin.
- Buscador con carteles de sugerencias, que completa los títulos al escribir y muestra resultados de Seerr («Solicitar», incluyendo actores con su filmografía para ver en Vidazmo o pedir) cuando Solicitudes propias está activo. En el móvil, Bibliotecas es una pestaña más de la barra de abajo.
- Solicitudes propias (Seerr), apagado de fábrica y configurable en *Administrador → Solicitudes*: buscar y pedir películas/series eligiendo perfil de calidad y temporadas, pestaña Pendientes con filtro Usuarios/Recomendaciones, aprobar eligiendo disco/carpeta, perfil y temporadas, historial con progreso de descargas, webhook local y etiqueta `VO` en audio original.
- Reiniciar el servidor desde *Administrador* permitido desde red local privada o Tailscale (nunca desde internet público).
- Mover una película o serie a otra carpeta desde sus 3 puntos, solo administradores y apagado de fábrica: lo hacen Radarr y Sonarr, entre las carpetas que ya tienen. Se configura en Administrador.
- «Se va pronto»: avisa 14 días antes de las películas que otro programa va a borrar, con etiqueta, fecha y fila en el inicio. Apagado de fábrica: en Administrador se pone un archivo JSON (`[{"tmdbId": 1, "fecha": "2027-03-03"}]`) y la cuenta cuyos favoritos las salvan.
- Borrar con aviso: una película o serie entera que se borra sigue viéndose 3, 7 o 14 días en «Se va pronto» y después se borra sola; en la Papelera se puede restaurar o borrar ya. También puede avisar de lo que está en las carpetas del botón de mover. Apagado de fábrica, en Administrador > Se va pronto.
- Seleccionar varias películas o series desde los 3 puntos de la biblioteca: añadir a una lista o colección, marcar como vistas o borrar.
- Papelera en el menú de usuario, para las cuentas que pueden borrar (el complemento da ese permiso una vez a cada administrador): ver lo borrado y restaurarlo. Necesita un servicio aparte en el servidor (`PapeleraUrl` en la configuración del complemento); sin él no aparece.
- El complemento se actualiza solo: instala la versión nueva y **reinicia Jellyfin** cuando nadie lo está usando (sin nada reproduciéndose, descargándose ni tareas en marcha). Se quita con `ActualizarSolo` en `false` en su configuración.

Cada día se comprueba si hay versión nueva de Jellyfin; si la hay, se aplica el parche, se compila, se prueba que abre y se publica sola.

## Cómo está organizado
| Carpeta | Contenido |
|---|---|
| `patches/android/` | Cambios en archivos de Jellyfin (los mínimos) |
| `extra/android/` | Archivos nuevos que se añaden encima |
| `web/` | Complemento de Jellyfin para la web |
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
