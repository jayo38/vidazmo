/* Vidazmo: aviso de versión nueva y «Comprobar actualizaciones» en el menú, solo para administradores. Para todos:
   pantalla de «reiniciando» mientras el servidor no está, y recarga de la página cuando vuelve con otra versión. */
(function () {
    'use strict';
    var DESCANSO = 10 * 60 * 1000;
    var LUEGO = 'vidazmo-actualizar-luego';
    var UN_DIA = 24 * 60 * 60 * 1000;
    var mirado = 0;
    var deQuien = '';
    var caja = null;
    var actualizando = false;
    var mia = (/[?&]v=([\d.]+)/.exec((document.currentScript || {}).src) || [])[1];
    var comparada = 0;
    var tocada = Date.now();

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
        try { localStorage.setItem(LUEGO + deQuien, JSON.stringify({ version: version, hasta: Date.now() + UN_DIA })); } catch (e) { /* da igual */ }
        cerrar();
    }

    function aplazada(version) {
        try {
            var l = JSON.parse(localStorage.getItem(LUEGO + deQuien) || '{}');
            return l.version === version && Date.now() < l.hasta;
        } catch (e) { return false; }
    }

    function corta(version) { return version.replace(/(\.0)+$/, '').replace(/^(\d+)$/, '$1.0'); }

    function viendoVideo() { return /^#\/?video/.test(location.hash) || !!document.querySelector('.videoPlayerContainer:not(.hide)'); }

    /* ---- Mientras el servidor no está ---- */
    var tapa = null;
    var escuchado = null;
    var dudando = false;

    function preguntar(ruta) {
        var corte = window.AbortController && new AbortController();
        var reloj = corte && setTimeout(function () { corte.abort(); }, 5000);
        return (original || window.fetch).call(window, window.ApiClient.getUrl(ruta), { cache: 'no-store', signal: corte ? corte.signal : undefined })
            .then(function (r) {
                if (r.ok) return r.json();
                var e = new Error('Respuesta ' + r.status);
                e.codigo = r.status;
                throw e;
            }).finally(function () { clearTimeout(reloj); });
    }

    /* Tapa la pantalla: lo que se ve debajo no responde. Se quita sola */
    function tapar(titulo, texto) {
        if (!tapa) {
            tapa = el('div', 'vidazmo-tapa');
            tapa.setAttribute('role', 'alert');
            tapa.appendChild(el('span', 'vidazmo-girando'));
            tapa.appendChild(el('strong', ''));
            tapa.appendChild(el('span', ''));
            tapa.desde = Date.now();
            document.body.appendChild(tapa);
            volver();
        }
        tapa.children[1].textContent = titulo;
        tapa.children[2].textContent = texto;
    }

    function reiniciando() { tapar('Reiniciando el servidor', 'Suele tardar menos de un minuto. Vuelve solo, no hace falta que hagas nada.'); tapa.reinicio = true; }

    function avisado() { reiniciando(); tapa.avisado = true; }

    function volver() {
        setTimeout(function () {
            Promise.all([preguntar('System/Info/Public'), preguntar('Vidazmo/Version')]).then(function (r) {
                // Al avisar todavía contesta: hasta que no se apaga no cuenta
                if (tapa.avisado && !tapa.caido && Date.now() - tapa.desde < 20000 && r[1].version === mia) return volver();
                if (tapa.reinicio && tapa.caido || r[1].version !== mia) return location.reload();
                // Solo era la conexión: se sigue donde se estaba
                tapa.remove();
                tapa = null;
                actualizando = false;
            }).catch(function (e) {
                tapa.caido = true;
                if (Date.now() - tapa.desde > 180000) {
                    tapar('El servidor tarda en volver', 'Se sigue intentando solo. Si no vuelve en un rato, avisa a quien lo lleva.');
                } else if (e.codigo) reiniciando();
                volver();
            });
        }, 2000);
    }

    /* Una petición ha fallado: puede ser un tropiezo, así que se pregunta dos veces antes de tapar nada */
    function dudar() {
        if (tapa || dudando || document.hidden || !window.ApiClient) return;
        dudando = true;
        preguntar('Vidazmo/Version').catch(function () {
            return new Promise(function (r) { setTimeout(r, 1500); }).then(function () { return preguntar('Vidazmo/Version'); });
        }).catch(function (e) {
            if (viendoVideo() || tapa) return;
            // Con respuesta de error, el servidor está arrancando. Sin respuesta no se sabe: puede ser la conexión de aquí
            if (e.codigo) reiniciando();
            else tapar('No hay conexión con el servidor', 'Puede que se esté reiniciando o que falle internet. Se vuelve a intentar solo.');
        }).then(function () { dudando = false; });
    }

    var original = window.fetch;
    function caida(codigo) { return codigo === 502 || codigo === 503 || codigo === 504 || (codigo >= 520 && codigo <= 530); }
    function delServidor(url) {
        try { return String(url && url.url || url).indexOf(window.ApiClient.serverAddress()) === 0; } catch (e) { return false; }
    }
    if (original) {
        window.fetch = function (url) {
            var p = original.apply(this, arguments);
            p.then(function (r) { if (caida(r.status) && delServidor(url)) dudar(); }, function (e) {
                if (e && e.name !== 'AbortError' && delServidor(url)) dudar();
            });
            return p;
        };
    }
    var abrir = XMLHttpRequest.prototype.open;
    XMLHttpRequest.prototype.open = function (m, url) {
        var x = this;
        if (!x.vidazmoMirada) {
            x.vidazmoMirada = true;
            x.addEventListener('error', function () { if (delServidor(x.vidazmoUrl)) dudar(); });
            x.addEventListener('load', function () { if (caida(x.status) && delServidor(x.vidazmoUrl)) dudar(); });
        }
        x.vidazmoUrl = url;
        return abrir.apply(this, arguments);
    };

    /* Jellyfin avisa a las páginas abiertas al empezar a apagarse */
    function escuchar() {
        var a = window.ApiClient;
        if (!a || a === escuchado || !a.subscribe) return;
        escuchado = a;
        a.subscribe(['ServerRestarting'], function () { if (!viendoVideo()) avisado(); });
    }

    /* ---- «Comprobar actualizaciones» ---- */
    var ICONO = 'M12 4V1L8 5l4 4V6c3.31 0 6 2.69 6 6 0 1.01-.25 1.97-.7 2.8l1.46 1.46C19.54 15.03 20 13.57 20 12c0-4.42-3.58-8-8-8zm0 14c-3.31 0-6-2.69-6-6 0-1.01.25-1.97.7-2.8L5.24 7.74C4.46 8.97 4 10.43 4 12c0 4.42 3.58 8 8 8v3l4-4-4-4v3z';
    var jefe = '';

    function esJefe() { return !!(window.vidazmoAdministrar && window.vidazmoAdministrar.es()); }

    /* La app Vidazmo busca la suya y, si la hay, abre su ventana. 'al_dia', 'nueva' o 'error' */
    function mirarApp() {
        var app = window.VidazmoApp;
        if (!app) return Promise.resolve('');
        app.comprobar();
        return new Promise(function (r) {
            var tope = Date.now() + 40000;
            setTimeout(function otra() {
                var e = app.estado();
                if (e === 'buscando' && Date.now() < tope) return setTimeout(otra, 300);
                r(e === 'buscando' ? 'error' : e);
            }, 300);
        });
    }

    /* Lo del servidor, solo para administradores; la app, para todos */
    function comprobar() {
        var a = window.ApiClient;
        if (actualizando) return;
        actualizando = true;
        avisar('Buscando actualizaciones…', [], true);
        var servidor = esJefe() ? a.getJSON(a.getUrl('Vidazmo/Actualizacion', { ya: true })).catch(function (e) {
            console.debug('Vidazmo', e);
            return {};
        }) : Promise.resolve(null);
        Promise.all([servidor, mirarApp()]).then(function (x) {
            var r = x[0];
            var app = x[1];
            if (r && r.nueva) {
                if (app === 'nueva') {
                    actualizando = false;
                    avisar('También hay una versión nueva del servidor (' + corta(r.nueva) + ').', [
                        ['Actualizar servidor', function () { actualizar(a, r.nueva); }],
                        ['Luego', function () { luego(r.nueva); }]
                    ]);
                    return;
                }
                return actualizar(a, r.nueva);
            }
            actualizando = false;
            if (r && mia && r.actual && r.actual !== mia && app !== 'nueva') return location.reload();
            var bien = [];
            var mal = [];
            if (app === 'al_dia') bien.push('la app (V' + window.VidazmoApp.version() + ')');
            if (app === 'error') mal.push('la app');
            if (r) { if (r.contesta) bien.push('el servidor (' + corta(r.actual) + ')'); else mal.push('el servidor'); }
            if (app === 'nueva' && !mal.length) return cerrar();
            avisar((bien.length ? 'Al día: ' + bien.join(' y ') + '. ' : '') + (mal.length ? 'No se ha podido comprobar ' + mal.join(' ni ') + '. Puede que falle internet.' : ''),
                (mal.length ? [['Reintentar', comprobar]] : []).concat([['Cerrar', cerrar]]));
        });
    }

    // para administrar.js y perfil.js
    window.vidazmoComprobar = comprobar;
    window.vidazmoPuedeComprobar = function () { return !!window.VidazmoApp || esJefe(); };

    function ponerEntrada() {
        var a = window.ApiClient;
        var quien = a && a.accessToken && a.accessToken() ? a.serverAddress() + a.getCurrentUserId() : '';
        if (quien !== jefe) document.querySelectorAll('.vidazmo-actualizar-entrada').forEach(function (x) { x.remove(); });
        if (!quien || quien !== jefe || !window.vidazmoEntrada) return;
        ['#app-user-menu', '.mainDrawer'].forEach(function (donde) {
            document.querySelectorAll(donde).forEach(function (menu) {
                if (menu.querySelector('.vidazmo-actualizar-entrada')) return;
                var modelo = menu.querySelector('.vidazmo-papelera-entrada') || menu.querySelector('a[href="#/metadata"]')
                    || menu.querySelector('a[href="#/mypreferencesmenu"], .btnSettings');
                var nueva = modelo && window.vidazmoEntrada(modelo, 'vidazmo-actualizar-entrada', 'Comprobar actualizaciones', 'sync', ICONO, comprobar);
                if (nueva) modelo.after(nueva);
            });
        });
    }

    function actualizar(a, version, igualmente) {
        actualizando = true;
        avisar('Actualizando Vidazmo…', [], true);
        a.ajax({ type: 'POST', url: a.getUrl('Vidazmo/Actualizacion', { igualmente: !!igualmente }) }).then(function () {
            cerrar();
            avisado();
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
            jefe = quien;
            ponerEntrada();
            return a.getJSON(a.getUrl('Vidazmo/Actualizacion')).then(function (r) {
                if (actualizando || quien !== deQuien || !r.nueva || aplazada(r.nueva)) return;
                avisar('Hay una versión nueva de Vidazmo: ' + corta(r.nueva), [
                    ['Actualizar ahora', function () { actualizar(a, r.nueva); }],
                    ['Luego', function () { luego(r.nueva); }]
                ]);
            });
        }).catch(function (e) { console.debug('Vidazmo', e); });
    }

    /* El servidor ya tiene otra versión que esta página: se recarga, pero nunca con un vídeo, escribiendo ni mientras se toca */
    function ponerseAlDia() {
        var a = window.ApiClient;
        if (!mia || actualizando || tapa || document.hidden || !a || !a.accessToken || !a.accessToken()) return;
        if (Date.now() - comparada < 60000) return;
        comparada = Date.now();
        preguntar('Vidazmo/Version').then(function (r) {
            if (!r.version || r.version === mia) return;
            var e = document.activeElement;
            var ocupada = viendoVideo() || Date.now() - tocada < 5000 || (e && /^(INPUT|TEXTAREA|SELECT)$/.test(e.tagName))
                || document.querySelector('.nowPlayingBar:not(.hide), .dialog.opened, [aria-modal="true"]') || /^#\/(dashboard|configurationpage|metadata)/.test(location.hash);
            if (ocupada) {
                comparada = Date.now() - 50000; // otra vez en 10 s
                return;
            }
            // Una vez por versión: si la página vieja se quedase guardada, no se recarga sin parar
            if (sessionStorage.getItem('vidazmo-recargada') === r.version) return;
            sessionStorage.setItem('vidazmo-recargada', r.version);
            location.reload();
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
            escuchar();
            mirar();
            ponerseAlDia();
        } catch (e) { console.debug('Vidazmo', e); }
    }

    ['pointerdown', 'touchmove', 'wheel', 'keydown'].forEach(function (t) {
        window.addEventListener(t, function () { tocada = Date.now(); }, { passive: true, capture: true });
    });
    var pendiente = false;
    document.addEventListener('DOMContentLoaded', function () {
        new MutationObserver(function () {
            if (pendiente) return;
            pendiente = true;
            setTimeout(function () {
                pendiente = false;
                try { ponerEntrada(); } catch (e) { console.debug('Vidazmo', e); }
            }, 250);
        }).observe(document.body, { childList: true, subtree: true });
    });
    setInterval(sinRomper, 3000);
    document.addEventListener('visibilitychange', function () {
        if (!document.hidden) comparada = 0;
        sinRomper();
    });
})();
