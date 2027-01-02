/* Pantallas al día: al marcar algo como visto, borrarlo o terminar un vídeo se refrescan solas, y al deslizar hacia
   abajo se recarga y el servidor busca novedades. Jellyfin espera 10 s y además reutiliza durante un minuto lo que ya tenía. */
(function () {
    'use strict';
    var TOPE = 72; // cuánto hay que deslizar
    var raiz = document.documentElement;
    var reloj = null;
    var cliente = null;
    var oculta = 0;

    function sesion() {
        var a = window.ApiClient;
        return a && a.accessToken && a.accessToken() && a.getCurrentUserId() ? a : null;
    }

    function enInicio() { return /^#\/home(\?|$)/.test(location.hash); }
    function deslizable() { return /^#\/(home|movies|tv)(\?|$)/.test(location.hash) && !raiz.classList.contains('layout-tv'); }

    /* El almacén de datos de la web no está a la vista: se saca de React. Si un día no aparece, solo se tarda más */
    function almacen() {
        if (cliente) return cliente;
        var sitio = document.getElementById('reactRoot');
        var clave = sitio && Object.keys(sitio).find(function (k) { return k.indexOf('__reactContainer$') === 0; });
        var f = clave && sitio[clave].stateNode && sitio[clave].stateNode.current;
        for (var n = 0; f && n < 60; n++, f = f.child) {
            var c = f.memoizedProps && f.memoizedProps.client;
            if (c && c.invalidateQueries) return (cliente = c);
        }
        return null;
    }

    function caducar(todo) {
        try {
            var c = almacen();
            if (c) c.invalidateQueries({ refetchType: todo ? 'active' : 'none' });
        } catch (e) { console.debug('Vidazmo', e); }
    }

    /* Repinta una fila solo si ha cambiado: así no parpadea */
    function fila(f) {
        if (!f.fetchData || !f.getItemsHtml) return Promise.resolve();
        if (f.paused) {
            f.needsRefresh = true;
            return Promise.resolve();
        }
        return f.fetchData().then(function (r) {
            if (!f.getItemsHtml) return;
            var html = f.vidazmoHtml;
            if (f.getItemsHtml(r.Items || r) === html) return;
            return f.refreshItems();
        });
    }

    function filas() {
        return [].slice.call(document.querySelectorAll('.homePage .itemsContainer')).filter(function (f) { return f.refreshItems; });
    }

    /* Cuándo se vio por última vez algo de cada serie: Jellyfin no lo dice en «A continuación» */
    function vistas() {
        var a = window.ApiClient;
        return a.getItems(a.getCurrentUserId(), {
            Recursive: true, IncludeItemTypes: 'Episode', Filters: 'IsPlayed', SortBy: 'DatePlayed', SortOrder: 'Descending',
            Limit: 200, EnableImages: false, EnableTotalRecordCount: false
        }).then(function (r) {
            var fechas = {};
            r.Items.forEach(function (x) {
                var f = Date.parse((x.UserData || {}).LastPlayedDate) || 0;
                if (x.SeriesId && !(fechas[x.SeriesId] >= f)) fechas[x.SeriesId] = f;
            });
            return fechas;
        });
    }

    function numero(x) { return (x.ParentIndexNumber || 0) * 10000 + (x.IndexNumber || 0); }

    /* Una tarjeta por serie, por donde se va: el capítulo a medias o el siguiente. Primero, lo último que se ha visto */
    function mezclar(aMedias, siguientes, fechas) {
        var lista = [];
        var series = {};
        function poner(x, fecha) {
            var p = { x: x, fecha: fecha, orden: lista.length };
            if (x.SeriesId) series[x.SeriesId] = p;
            lista.push(p);
        }
        aMedias.forEach(function (x) {
            var fecha = Date.parse((x.UserData || {}).LastPlayedDate) || 0;
            var ya = x.SeriesId && series[x.SeriesId];
            if (!ya) poner(x, fecha);
            else if (fecha > ya.fecha) { ya.x = x; ya.fecha = fecha; }
        });
        siguientes.forEach(function (x) {
            var fecha = fechas[x.SeriesId] || 0;
            var ya = x.SeriesId && series[x.SeriesId];
            if (!ya) poner(x, fecha);
            // Se dejó uno a medias, pero después se han visto otros más adelante
            else if (fecha > ya.fecha && numero(x) > numero(ya.x)) { ya.x = x; ya.fecha = fecha; }
        });
        return lista.sort(function (p, q) { return q.fecha - p.fecha || p.orden - q.orden; }).slice(0, 24).map(function (p) { return p.x; });
    }

    /* «A continuación» se mete en «Seguir viendo»: es seguir con la misma serie. Si falta una de las dos, no se toca nada */
    function juntar() {
        if (raiz.classList.contains('layout-tv')) return;
        document.querySelectorAll('.homePage .sections').forEach(function (s) {
            var enlace = s.querySelector('.sectionTitleContainer a[href*="nextup"]');
            var seccion = enlace && enlace.closest('.verticalSection');
            var siguiente = seccion && seccion.querySelector('.itemsContainer');
            var viendo = [].slice.call(s.querySelectorAll('.itemsContainer[data-monitor="videoplayback,markplayed"]')).find(function (f) { return f !== siguiente; });
            if (!siguiente || !viendo || siguiente.vidazmoJunta || !siguiente.fetchData || !viendo.fetchData) return;
            siguiente.vidazmoJunta = true;
            var medias = viendo.fetchData;
            var luego = siguiente.fetchData;
            siguiente.fetchData = function () { return Promise.resolve([]); };
            viendo.fetchData = function () {
                return Promise.all([
                    medias.call(viendo),
                    luego.call(siguiente).catch(function (e) { console.debug('Vidazmo', e); return []; }),
                    vistas().catch(function (e) { console.debug('Vidazmo', e); return {}; })
                ]).then(function (r) { return mezclar(r[0].Items || r[0], r[1].Items || r[1], r[2]); });
            };
            // Por si Jellyfin ya las había pedido por separado
            [viendo, siguiente].forEach(function (f) {
                if (f.vidazmo || f.children.length) fila(f).catch(function (e) { console.debug('Vidazmo', e); });
            });
        });
    }

    function preparar() {
        juntar();
        filas().forEach(function (f) {
            if (f.vidazmo || !f.getItemsHtml) return;
            f.vidazmo = true;
            var pinta = f.getItemsHtml;
            f.getItemsHtml = function (cosas) {
                var html = pinta.apply(this, arguments);
                try {
                    if (window.vidazmoFilas && window.vidazmoFilas.tarjetas) html = window.vidazmoFilas.tarjetas(f, cosas, html);
                } catch (e) { console.debug('Vidazmo', e); }
                return (f.vidazmoHtml = html);
            };
            if (f.children.length) fila(f).catch(function (e) { console.debug('Vidazmo', e); }); // se pintó antes de llegar aquí
            // Jellyfin avisa aquí y se queda esperando 10 s, que empiezan de cero con cada aviso
            f.notifyRefreshNeeded = function () {
                if (f.paused) f.needsRefresh = true;
                cambio();
            };
        });
    }

    /* nueva: con portada nueva, como al recargar la página */
    function refrescar(nueva) {
        clearTimeout(reloj);
        reloj = null;
        if (!sesion()) return Promise.resolve();
        caducar(nueva);
        var espera = filas().map(fila);
        ['vidazmoInicio', 'vidazmoFilas', 'vidazmoFicha'].forEach(function (m) {
            try {
                if (window[m] && window[m].alDia) espera.push(window[m].alDia(nueva));
            } catch (e) { console.debug('Vidazmo', e); }
        });
        return Promise.all(espera.map(function (p) { return Promise.resolve(p).catch(function (e) { console.debug('Vidazmo', e); }); }));
    }

    function cambio() {
        clearTimeout(reloj);
        reloj = setTimeout(function () {
            // Repintar mientras se están marcando varias cosas perdería la selección
            if (document.querySelector('.selectionCommandsPanel')) cambio();
            else refrescar();
        }, 250);
    }

    /* ---- Enterarse en el momento, sin esperar al aviso del servidor ---- */
    function importa(metodo, url) {
        metodo = String(metodo || 'GET').toUpperCase();
        if (metodo === 'GET' || metodo === 'HEAD') return false;
        return /\/(?:User)?PlayedItems\/|\/(?:User)?FavoriteItems\/|\/Sessions\/Playing\/Stopped/i.test(url) || (metodo === 'DELETE' && /\/Items(?:\/|\?)/i.test(url));
    }

    /* Borrar una película o serie puede no quitarla todavía (Borrados.cs): se dice hasta cuándo está */
    function avisarSeVa(fecha) {
        if (!fecha || !window.vidazmoFilas) return;
        window.Dashboard.alert(window.vidazmoFilas.cuando(fecha) + '. Hasta entonces se puede ver. En la Papelera puedes restaurarla o borrarla ya.');
    }

    var pedir = window.fetch;
    if (pedir) {
        window.fetch = function (que, como) {
            var r = pedir.apply(this, arguments);
            try {
                if (importa((como && como.method) || (que && que.method), String((que && que.url) || que))) {
                    r.then(function (x) {
                        if (!x.ok) return;
                        cambio();
                        avisarSeVa(x.headers.get('X-Vidazmo-SeVa'));
                    }, function () {});
                }
            } catch (e) { console.debug('Vidazmo', e); }
            return r;
        };
    }
    var abrir = XMLHttpRequest.prototype.open;
    XMLHttpRequest.prototype.open = function (metodo, url) {
        try {
            if (importa(metodo, String(url))) {
                this.addEventListener('load', function () {
                    if (this.status >= 300) return;
                    cambio();
                    avisarSeVa(this.getResponseHeader('X-Vidazmo-SeVa'));
                });
            }
        } catch (e) { console.debug('Vidazmo', e); }
        return abrir.apply(this, arguments);
    };

    document.addEventListener('visibilitychange', function () {
        if (document.hidden) oculta = Date.now();
        else if (oculta && Date.now() - oculta > 60000 && !/^#\/video/.test(location.hash)) cambio();
    });

    // Al girar el móvil, lo que se está viendo pasa de vertical a horizontal
    var estrecho = window.matchMedia && matchMedia('(max-width: 899px)');
    if (estrecho && estrecho.addEventListener) estrecho.addEventListener('change', cambio);

    /* ---- Buscar novedades en las carpetas ---- */
    var buscando = null;
    function buscar() {
        var a = sesion();
        if (!a) return Promise.resolve();
        if (buscando) return buscando;
        var url = a.getUrl('Vidazmo/Novedades');
        var hasta = Date.now() + 5 * 60000;
        var vistos = null;
        var mirar = function (r) {
            if (vistos === null) vistos = r.cambios;
            if (r.cambios !== vistos) {
                vistos = r.cambios;
                cambio();
            }
            if (!r.buscando || Date.now() > hasta) return;
            return new Promise(function (listo) { setTimeout(listo, 2000); })
                .then(function () { return a.getJSON(url); }).then(mirar);
        };
        buscando = a.ajax({ type: 'POST', url: url, dataType: 'json' }).then(mirar)
            .catch(function (e) { console.debug('Vidazmo', e); })
            .then(function () { buscando = null; });
        return buscando;
    }

    function esperar(ms) { return new Promise(function (r) { setTimeout(r, ms); }); }

    /* ---- Deslizar hacia abajo ---- */
    var rueda = null;
    var cargando = false;
    var dedo = null;

    function mover(y, suelto) {
        if (!rueda) {
            rueda = document.createElement('div');
            rueda.className = 'vidazmo-recargar';
            rueda.setAttribute('role', 'status');
            rueda.setAttribute('aria-label', 'Actualizando');
            rueda.appendChild(document.createElement('span'));
            document.body.appendChild(rueda);
        }
        rueda.classList.toggle('vidazmo-suelto', !!suelto);
        rueda.classList.toggle('vidazmo-lista', y >= TOPE);
        rueda.style.transform = 'translate(-50%, ' + Math.min(y, TOPE * 1.25) + 'px)';
        rueda.style.opacity = Math.min(1, y / (TOPE * .6));
        if (!cargando) rueda.firstChild.style.transform = 'rotate(' + y * 4 + 'deg)';
    }

    function recargar() {
        if (cargando) return;
        cargando = true;
        mover(TOPE, true);
        rueda.firstChild.style.transform = '';
        rueda.classList.add('vidazmo-cargando');
        // Lo que ya sabe el servidor sale al momento. La rueda sigue mientras busca, pero no más de 10 s
        Promise.all([refrescar(true), Promise.race([buscar(), esperar(10000)]), esperar(600)]).then(function () {
            cargando = false;
            rueda.classList.remove('vidazmo-cargando');
            mover(0, true);
        });
    }

    function sigue(e) {
        if (!dedo) return;
        var t = e.touches[0];
        var y = t.clientY - dedo.y;
        if (!dedo.tira) {
            // Se decide con el primer movimiento: después, el navegador ya no deja parar el suyo
            if (e.touches.length > 1 || y <= Math.abs(t.clientX - dedo.x) || !e.cancelable) return soltar();
            dedo.tira = true;
        }
        e.preventDefault();
        dedo.va = Math.max(0, y * .5);
        mover(dedo.va);
    }

    function soltar(e) {
        window.removeEventListener('touchmove', sigue);
        var d = dedo;
        dedo = null;
        if (!d || !d.tira) return;
        if (e && e.type === 'touchend' && d.va >= TOPE) recargar();
        else mover(0, true);
    }

    window.addEventListener('touchstart', function (e) {
        if (dedo) return soltar();
        if (cargando || e.touches.length !== 1 || window.pageYOffset > 0 || !deslizable() || !sesion()) return;
        // Con un menú o una hoja abiertos, no
        if (document.querySelector('.dialogContainer .opened, .dialog.opened, .MuiModal-root:not([aria-hidden="true"]), [aria-modal="true"]')) return;
        dedo = { x: e.touches[0].clientX, y: e.touches[0].clientY };
        window.addEventListener('touchmove', sigue, { passive: false });
    }, { passive: true });
    window.addEventListener('touchend', soltar);
    window.addEventListener('touchcancel', soltar);

    /* ---- Arranque ---- */
    // Recargar la página en el ordenador hace lo mismo que deslizar
    var recargada = false;
    try { recargada = performance.getEntriesByType('navigation')[0].type === 'reload'; } catch (e) { console.debug('Vidazmo', e); }

    var pendiente = false;
    function pronto() {
        if (pendiente) return;
        pendiente = true;
        requestAnimationFrame(function () {
            pendiente = false;
            try {
                raiz.classList.toggle('vidazmo-deslizable', deslizable());
                if (!enInicio()) return;
                preparar();
                if (recargada && sesion() && document.querySelector('.homePage .itemsContainer .card')) {
                    recargada = false;
                    refrescar();
                    buscar();
                }
            } catch (e) { console.debug('Vidazmo', e); }
        });
    }
    window.addEventListener('hashchange', pronto);
    document.addEventListener('DOMContentLoaded', function () {
        pronto();
        new MutationObserver(function () {
            // Sin esperar: las filas recién puestas se preparan antes de que Jellyfin las pinte
            try { if (enInicio()) preparar(); } catch (e) { console.debug('Vidazmo', e); }
            pronto();
        }).observe(document.body, { childList: true, subtree: true });
    });
})();
