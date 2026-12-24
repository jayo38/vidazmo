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

    subtitulos();
    setInterval(subtitulos, 3000);
})();
