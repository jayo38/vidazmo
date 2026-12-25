/* Vidazmo: aviso de versión nueva del complemento, solo para administradores. Se mira al entrar y al volver a la app. */
(function () {
    'use strict';
    var DESCANSO = 10 * 60 * 1000;
    var LUEGO = 'vidazmo-actualizar-luego';
    var UN_DIA = 24 * 60 * 60 * 1000;
    var mirado = 0;
    var deQuien = '';
    var caja = null;
    var actualizando = false;

    function el(tipo, clase, texto) {
        var e = document.createElement(tipo);
        e.className = clase;
        if (texto) e.textContent = texto;
        return e;
    }

    /* botones: [[texto, acción], ...] */
    function avisar(texto, botones, espera) {
        if (!caja) {
            caja = el('div', 'vidazmo-aviso vidazmo-actualizar');
            caja.setAttribute('role', 'status');
        }
        caja.textContent = '';
        if (!texto) return caja.remove();
        var dibujo = el('span', espera ? 'vidazmo-girando' : 'material-icons system_update_alt');
        dibujo.setAttribute('aria-hidden', 'true');
        caja.appendChild(dibujo);
        caja.appendChild(el('span', 'vidazmo-aviso-texto', texto));
        var fila = el('span', 'vidazmo-actualizar-botones');
        (botones || []).forEach(function (b) {
            var e = el('button', 'vidazmo-aviso-boton', b[0]);
            e.type = 'button';
            e.addEventListener('click', b[1]);
            fila.appendChild(e);
        });
        caja.appendChild(fila);
        if (caja.parentNode !== document.body) document.body.appendChild(caja);
        colocar();
    }

    function cerrar() { avisar(''); }

    function luego(version) {
        try { localStorage.setItem(LUEGO, JSON.stringify({ version: version, hasta: Date.now() + UN_DIA })); } catch (e) { /* da igual */ }
        cerrar();
    }

    function aplazada(version) {
        try {
            var l = JSON.parse(localStorage.getItem(LUEGO) || '{}');
            return l.version === version && Date.now() < l.hasta;
        } catch (e) { return false; }
    }

    function corta(version) { return version.replace(/(\.0)+$/, '').replace(/^(\d+)$/, '$1.0'); }

    function viendoVideo() { return /^#\/?video/.test(location.hash) || !!document.querySelector('.videoPlayerContainer:not(.hide)'); }

    /* Jellyfin tarda un poco en volver: se pregunta hasta que contesta ya con la versión nueva */
    function esperar(a, version) {
        var limite = Date.now() + 3 * 60 * 1000;
        (function otra() {
            setTimeout(function () {
                a.getJSON(a.getUrl('Vidazmo/Actualizacion')).then(function (r) {
                    if (r.actual === version) location.reload();
                    else throw new Error('todavía no');
                }).catch(function () {
                    if (Date.now() < limite) return otra();
                    actualizando = false;
                    avisar('Está tardando más de lo normal. Vuelve a entrar en un rato.', [['Cerrar', cerrar]]);
                });
            }, 2000);
        })();
    }

    function actualizar(a, version, igualmente) {
        actualizando = true;
        avisar('Actualizando Vidazmo…', [], true);
        a.ajax({ type: 'POST', url: a.getUrl('Vidazmo/Actualizacion', { igualmente: !!igualmente }) }).then(function () {
            avisar('Reiniciando el servidor. Vuelve solo en un momento…', [], true);
            esperar(a, version);
        }).catch(function (e) {
            actualizando = false;
            if (e && e.status === 409) ocupado(a, version);
            else avisar('No se ha podido actualizar. Puede que falle internet en el servidor.', [
                ['Reintentar', function () { actualizar(a, version, igualmente); }],
                ['Cerrar', cerrar]
            ]);
        });
    }

    function ocupado(a, version) {
        avisar('Alguien está viendo o descargando algo. Si actualizas ahora, se corta.', [
            ['Actualizar igualmente', function () { actualizar(a, version, true); }],
            ['Luego', function () { luego(version); }]
        ]);
    }

    function mirar() {
        var a = window.ApiClient;
        if (actualizando || document.hidden || !a || !a.accessToken || !a.accessToken() || viendoVideo()) return;
        var quien = a.serverAddress() + a.getCurrentUserId();
        if (quien !== deQuien) {
            // Ha entrado otra persona: lo que hubiera no va con ella
            deQuien = quien;
            mirado = 0;
            cerrar();
        }
        if (Date.now() - mirado < DESCANSO) return;
        mirado = Date.now();
        a.getCurrentUser().then(function (u) {
            if (!u || !u.Policy || !u.Policy.IsAdministrator) return;
            return a.getJSON(a.getUrl('Vidazmo/Actualizacion')).then(function (r) {
                if (actualizando || quien !== deQuien || !r.nueva || aplazada(r.nueva)) return;
                avisar('Hay una versión nueva de Vidazmo: ' + corta(r.nueva), [
                    ['Actualizar ahora', function () { actualizar(a, r.nueva); }],
                    ['Luego', function () { luego(r.nueva); }]
                ]);
            });
        }).catch(function (e) { console.debug('Vidazmo', e); });
    }

    function colocar() {
        if (!caja || !caja.parentNode) return;
        // Encima de un vídeo no se deja el aviso
        caja.hidden = !actualizando && viendoVideo();
        // Por encima de la barra de lo que suena, si está a la vista
        var pie = document.querySelector('.nowPlayingBar:not(.hide)');
        var alto = pie ? window.innerHeight - pie.getBoundingClientRect().top : 0;
        caja.style.bottom = alto > 0 && alto < window.innerHeight / 2 ? (alto + 8) + 'px' : '';
    }

    function sinRomper() {
        try {
            colocar();
            mirar();
        } catch (e) { console.debug('Vidazmo', e); }
    }

    setInterval(sinRomper, 3000);
    document.addEventListener('visibilitychange', sinRomper);
})();
