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

    /* Enhanced pone su letra por encima de todo, a menos de la mitad que la nuestra, y anula hasta el ajuste de tamaño de Jellyfin.
       A quien no ha elegido nada en Enhanced se le deja lo de Vidazmo. No se guarda nada: su ajuste solo cambia mientras lo lee. */
    function sinEnhanced() {
        var je = window.JellyfinEnhanced;
        var suyo = je && je.applySavedStylesWhenReady;
        if (!suyo || suyo.vidazmo) return;
        je.applySavedStylesWhenReady = function () {
            var s = je.currentSettings || {};
            var elegido = (s.selectedFontSizePresetIndex != null && s.selectedFontSizePresetIndex !== 2) || s.selectedStylePresetIndex
                || s.selectedFontFamilyPresetIndex || s.selectedTextEffectPresetIndex || s.usingCustomColors;
            var antes = s.disableCustomSubtitleStyles;
            if (!elegido) s.disableCustomSubtitleStyles = true;
            try { return suyo.apply(this, arguments); } finally { s.disableCustomSubtitleStyles = antes; }
        };
        je.applySavedStylesWhenReady.vidazmo = true;
        je.applySavedStylesWhenReady();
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

    /* La tele no está en Tailscale: si el móvil entra por ahí, se le manda la dirección que diga el servidor */
    var direccionTele = null;
    function tele() {
        var sesion = window.chrome && window.chrome.cast && window.chrome.cast.Session;
        var a = window.ApiClient;
        if (!sesion || !a || !a.accessToken() || !/^https?:\/\/(100\.(6[4-9]|[7-9]\d|1[01]\d|12[0-7])\.|[^/:]+\.ts\.net)/i.test(a.serverAddress())) return;
        if (direccionTele === null) {
            direccionTele = '';
            a.getJSON(a.getUrl('Vidazmo/Tele')).then(function (r) {
                direccionTele = (r.direccion || '').replace(/\/+$/, '');
            }).catch(function () { direccionTele = null; });
        }
        if (sesion.prototype.vidazmo) return;
        sesion.prototype.vidazmo = true;
        var enviar = sesion.prototype.sendMessage;
        sesion.prototype.sendMessage = function (canal, mensaje) {
            var todo = [].slice.call(arguments);
            try {
                var m = typeof mensaje === 'string' ? JSON.parse(mensaje) : mensaje;
                if (direccionTele && m.serverAddress) {
                    m.serverAddress = direccionTele;
                    todo[1] = typeof mensaje === 'string' ? JSON.stringify(m) : m;
                }
            } catch (e) { console.debug('Vidazmo', e); }
            return enviar.apply(this, todo);
        };
    }

    /* Con nuestro reproductor registrado en Google, la tele abre ese en vez del de Jellyfin */
    function receptor() {
        var c = window.chrome && window.chrome.cast;
        if (!window.vidazmoReceptor || !c || !c.SessionRequest) return false;
        if (c.SessionRequest.vidazmo) return true;
        var antes = c.SessionRequest;
        var nuevo = function (id) {
            var todo = [].slice.call(arguments);
            todo[0] = window.vidazmoReceptor;
            return new (Function.prototype.bind.apply(antes, [null].concat(todo)))();
        };
        nuevo.prototype = antes.prototype;
        nuevo.vidazmo = true;
        c.SessionRequest = nuevo;
        return true;
    }
    if (window.vidazmoReceptor) {
        var mirar = setInterval(function () { if (receptor()) clearInterval(mirar); }, 50);
        document.addEventListener('chromecastloaded', function () { receptor(); });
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
        try { sinEnhanced(); } catch (e) { console.debug('Vidazmo', e); }
        try { tele(); } catch (e) { console.debug('Vidazmo', e); }
    }, 3000);
})();
