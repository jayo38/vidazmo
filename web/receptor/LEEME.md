# Reproductor de Vidazmo para la tele

La página que abre el Chromecast. La sirve el complemento en `/Vidazmo/Receptor/index.html`.

- `tele.js`, `tele.css`, `index.html`: lo nuestro. Botones en pantalla que se mueven con la cruceta y dan las mismas órdenes que el móvil.
- `oficial.*` y los dibujos con código en el nombre: receptor oficial de Jellyfin sin cambios, bajado el 25/12/2026 de `https://apps.jellyfin.org/chromecast/stable/` (`index-B4R--BHo.js` e `index-DHRdBxhw.css`). Código fuente: https://github.com/jellyfin/jellyfin-chromecast, GPL-2.0-or-later.

Para ponerlo al día: bajar otra vez esos archivos y pasar las pruebas. `tele.js` depende de tres cosas suyas: el canal `urn:x-cast:com.connectsdk`, las órdenes que manda el móvil y `window.MaxBitrate`.
