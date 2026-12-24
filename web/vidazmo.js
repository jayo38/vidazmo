/* Vidazmo: ajustes de fábrica de la web. Todo falla en silencio: sin esto queda la web oficial. */
(function () {
    'use strict';
    var CLAVE = 'localplayersubtitleappearance3';

    function usuario() {
        var c = JSON.parse(localStorage.getItem('jellyfin_credentials') || '{}');
        return c.Servers && c.Servers[0] && c.Servers[0].UserId;
    }

    function subtitulos() {
        try {
            var id = usuario();
            if (!id) return;
            var clave = id + '-' + CLAVE;
            var guardado = localStorage.getItem(clave);
            var a = JSON.parse(guardado || '{}');
            // Solo si nunca se ha tocado: usar el dibujado propio de la web, que permite dar estilo
            if (!guardado) {
                a = { subtitleStyling: 'Custom', vidazmo: 1 };
                localStorage.setItem(clave, JSON.stringify(a));
            }
            // Al guardar los ajustes de subtítulos, la web añade los suyos: entonces mandan esos
            var propios = ['textSize', 'textWeight', 'dropShadow', 'font', 'textColor', 'textBackground'];
            var tocado = propios.some(function (k) { return a[k] !== undefined; });
            document.documentElement.classList.toggle('vidazmo-subtitulos', a.vidazmo === 1 && !tocado);
        } catch (e) { console.debug('Vidazmo', e); }
    }

    /* Sin sesión, la web no sabe el nombre del servidor y pone "Jellyfin" en el título, junto al logo y en el menú.
       Se cambia antes de que llegue a pintarse. */
    function nombre() {
        if (/^jellyfin$/i.test(document.title)) document.title = 'Vidazmo';
        document.querySelectorAll('header .MuiButton-root, .MuiDrawer-root .MuiListItemText-primary').forEach(function (e) {
            e.childNodes.forEach(function (n) {
                if (n.nodeType === 3 && /^jellyfin$/i.test(n.nodeValue)) n.nodeValue = 'Vidazmo';
            });
        });
    }

    /* En la app, cerrar sesión abre la lista de servidores. Aquí vuelve al inicio de sesión del mismo servidor,
       que ya trae su propio botón para cambiar de servidor. */
    function cerrarSesion() {
        var app = window.NativeShell;
        if (!app || !app.selectServer || app.vidazmo) return;
        app.vidazmo = true;
        var cerrada = 0;
        var elegir = app.selectServer;
        var antes = app.onLocalUserSignedOut;
        app.onLocalUserSignedOut = function () {
            cerrada = Date.now();
            if (antes) return antes.apply(app, arguments);
        };
        app.selectServer = function () {
            var alSalir = Date.now() - cerrada < 5000;
            cerrada = 0;
            if (alSalir) location.replace('#/login');
            else elegir.apply(app, arguments);
        };
    }

    try {
        document.addEventListener('DOMContentLoaded', function () {
            nombre();
            new MutationObserver(nombre).observe(document.documentElement, { childList: true, subtree: true, characterData: true });
        });
    } catch (e) { console.debug('Vidazmo', e); }

    subtitulos();
    setInterval(function () {
        subtitulos();
        // La app define lo suyo después de cargar la página
        cerrarSesion();
    }, 3000);
})();
