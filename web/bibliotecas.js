/* Páginas de biblioteca (Películas, Series…) y barra inferior del móvil, en vez del menú lateral.
   Se añade por encima de lo de Jellyfin. Si algo falla, queda lo oficial. */
(function () {
    'use strict';
    var raiz = document.documentElement;
    var barra = null;
    var hoja = null;

    function el(tipo, clase, texto) {
        var e = document.createElement(tipo);
        if (clase) e.className = clase;
        if (texto) e.textContent = texto;
        return e;
    }

    function icono(nombre) {
        var i = el('span', 'material-icons ' + nombre);
        i.setAttribute('aria-hidden', 'true');
        return i;
    }

    function api() {
        var a = window.ApiClient;
        return a && a.getCurrentUserId() ? a : null;
    }

    /* ---- Barra inferior ---- */
    var SIN_BARRA = /^#\/(video|login|selectserver|addserver|wizard|forgotpassword|dashboard|configurationpage|metadata)/;
    var BOTONES = [
        { texto: 'Inicio', icono: 'home', a: '#/home', es: function (h) { return /^#\/home/.test(h) && !/tab=1/.test(h); } },
        { texto: 'Bibliotecas', icono: 'video_library', accion: abrirHoja, es: function (h) { return /[?&](topParentId|parentId)=/i.test(h) && !/^#\/(details|search)/.test(h); } },
        { texto: 'Buscar', icono: 'search', a: '#/search', es: function (h) { return /^#\/search/.test(h); } },
        { texto: 'Favoritos', icono: 'favorite', a: '#/home?tab=1', es: function (h) { return /^#\/home.*tab=1/.test(h); } }
    ];

    function ponerBarra() {
        var hace = !!api() && !raiz.classList.contains('layout-tv') && !!location.hash && !SIN_BARRA.test(location.hash);
        if (raiz.classList.contains('vidazmo-con-nav') !== hace) raiz.classList.toggle('vidazmo-con-nav', hace);
        if (!hace) return;
        if (!barra) {
            barra = el('nav', 'vidazmo-nav');
            barra.setAttribute('aria-label', 'Principal');
            BOTONES.forEach(function (d) {
                var b = el(d.a ? 'a' : 'button', 'vidazmo-nav-boton');
                b.draggable = false;
                if (d.a) b.href = d.a; else b.type = 'button';
                b.appendChild(icono(d.icono));
                b.appendChild(el('span', '', d.texto));
                b.addEventListener('click', function (e) {
                    if (d.accion) return d.accion();
                    if (!hoja && !d.es(location.hash)) return; // enlace normal
                    e.preventDefault();
                    cerrarHoja(function () {
                        if (!d.es(location.hash)) location.hash = d.a;
                        else window.scrollTo({ top: 0, behavior: 'smooth' }); // ya estamos ahí: arriba del todo
                    });
                });
                barra.appendChild(b);
            });
        }
        if (!barra.isConnected) document.body.appendChild(barra);
        BOTONES.forEach(function (d, n) {
            var b = barra.children[n];
            var activo = hoja ? !!d.accion : d.es(location.hash);
            if (activo === b.hasAttribute('aria-current')) return;
            if (activo) b.setAttribute('aria-current', 'page'); else b.removeAttribute('aria-current');
        });
    }

    /* ---- Bibliotecas, en una hoja que sube desde abajo ---- */
    function ruta(v) {
        var pagina = { movies: 'movies', tvshows: 'tv', music: 'music', livetv: 'livetv', homevideos: 'homevideos', musicvideos: 'musicvideos', books: 'books', boxsets: 'boxsets', playlists: 'playlists' }[v.CollectionType];
        if (pagina) return '#/' + pagina + '?topParentId=' + v.Id + '&collectionType=' + v.CollectionType;
        return '#/mixed?topParentId=' + v.Id + '&collectionType=' + (v.CollectionType || 'unknown');
    }

    /* La abre y la cierra el sistema de capas de mando.js: así el botón atrás la cierra */
    function cerrarHoja(despues) {
        if (hoja) window.vidazmoCapas.cerrar(despues);
        else if (despues) despues();
    }

    function abrirHoja() {
        if (hoja) return cerrarHoja();
        var a = api();
        if (!a || !window.vidazmoCapas) return;
        var h = hoja = window.vidazmoCapas.abrir('vidazmo-hoja-bibliotecas', 'Bibliotecas', function () {
            hoja = null;
            ponerBarra();
        });
        h.addEventListener('click', function (e) { if (e.target === h) cerrarHoja(); });
        var d = el('div', 'vidazmo-hoja-panel');
        d.appendChild(el('h2', '', 'Bibliotecas'));
        var c = el('div', 'vidazmo-hoja-rejilla');
        d.appendChild(c);
        h.appendChild(d);
        ponerBarra();
        a.getUserViews({}, a.getCurrentUserId()).then(function (r) {
            if (hoja !== h) return;
            r.Items.forEach(function (v) {
                var t = el('a', 'vidazmo-hoja-biblioteca');
                t.draggable = false;
                // El enlace que ya usa Jellyfin en su menú, si está; si no, el equivalente
                var suyo = document.querySelector('.MuiDrawer-root a[href*="' + v.Id + '"], .vidazmo-pastillas a[href*="' + v.Id + '"]');
                t.href = suyo ? suyo.getAttribute('href') : ruta(v);
                var tag = v.ImageTags && v.ImageTags.Primary;
                if (tag) {
                    var i = el('img');
                    i.alt = '';
                    i.src = a.getScaledImageUrl(v.Id, { type: 'Primary', tag: tag, maxWidth: 480, quality: 80 });
                    i.onerror = function () { i.remove(); };
                    t.appendChild(i);
                }
                t.appendChild(el('span', '', v.Name));
                t.addEventListener('click', function (e) {
                    e.preventDefault();
                    cerrarHoja(function () { location.hash = t.getAttribute('href'); });
                });
                c.appendChild(t);
            });
        }).catch(function (e) { console.debug('Vidazmo', e); cerrarHoja(); });
    }

    /* ---- Página de una biblioteca ---- */
    function pagina() {
        var menu = document.querySelector('#library-view-menu');
        var barras = document.querySelectorAll('header.MuiAppBar-root > .MuiToolbar-root');
        var suya = barras[1];
        var hace = !!(menu && suya) && !raiz.classList.contains('layout-tv');
        if (raiz.classList.contains('vidazmo-biblio') !== hace) raiz.classList.toggle('vidazmo-biblio', hace);
        if (!hace) return;

        // Con botón de atrás (solo en la app), el título va a su derecha
        var atras = [].filter.call(barras[0].children, function (b) { return b.tagName === 'BUTTON'; }).length > 1;
        if (raiz.classList.contains('vidazmo-biblio-atras') !== atras) raiz.classList.toggle('vidazmo-biblio-atras', atras);

        var todas = document.querySelectorAll('.libraryPage[data-title]');
        var pag = todas[todas.length - 1];
        var opciones = [].slice.call(menu.querySelectorAll('[role="menuitem"]'));
        var elegida = opciones.findIndex(function (o) { return o.classList.contains('Mui-selected'); });
        var titulo = pag ? pag.getAttribute('data-title') : '';

        var mia = suya.querySelector('.vidazmo-biblio-cabecera');
        var firma = titulo + '|' + elegida + '|' + opciones.map(function (o) { return o.textContent; }).join('|');
        if (!mia) {
            mia = el('div', 'vidazmo-biblio-cabecera');
            mia.appendChild(el('h1', 'vidazmo-biblio-titulo'));
            mia.appendChild(el('div', 'vidazmo-biblio-pestanas scrollX'));
            suya.insertBefore(mia, suya.firstChild);
        }
        if (mia.vidazmoFirma !== firma) {
            mia.vidazmoFirma = firma;
            mia.firstChild.textContent = titulo;
            var p = mia.lastChild;
            var iba = p.scrollLeft;
            p.textContent = '';
            // Sin pestañas: todo eso ya está en «Filtrar». Solo en música y tele en directo no hay otro camino
            var conPestanas = /^#\/(music|livetv)\b/.test(location.hash);
            opciones.forEach(function (o, n) {
                // Si Jellyfin abre otra vista (se puede elegir en sus ajustes), un botón para volver al catálogo
                if (!conPestanas && (n || elegida < 1)) return;
                var b = el('button', '', n ? o.textContent : conPestanas ? 'Todo' : 'Ver todo');
                b.type = 'button';
                if (n === elegida) b.setAttribute('aria-current', 'true');
                b.addEventListener('click', function () {
                    // Jellyfin rehace su menú: se busca la opción en el momento
                    var ahora = document.querySelectorAll('#library-view-menu [role="menuitem"]')[n];
                    if (ahora) ahora.click();
                    window.scrollTo(0, 0);
                });
                p.appendChild(b);
            });
            p.scrollLeft = iba;
        }

        raiz.classList.toggle('vidazmo-biblio-musica', /^#\/(music|playlists)\b/.test(location.hash));

        // Las flechas de página, solo si hay más de una
        var grupos = suya.querySelectorAll('.MuiButtonGroup-text');
        var flechas = grupos.length > 1 ? grupos[grupos.length - 1].querySelectorAll('button') : [];
        var hay = [].some.call(flechas, function (f) { return !f.disabled; });
        suya.classList.toggle('vidazmo-biblio-una', !hay);

        // Portada con títulos de esta biblioteca, en la primera pestaña y sin filtros puestos
        var padre = (/[?&]topParentId=([^&]+)/.exec(location.hash) || [])[1];
        var filtrada = !!suya.querySelector('.MuiChip-root ~ button') || (flechas.length && !flechas[0].disabled);
        var toca = pag && padre && elegida === 0 && !filtrada && /^#\/(movies|tv)\b/.test(location.hash) && window.vidazmoInicio && api();
        var caja = pag && pag.querySelector('.vidazmo-portada');
        if (caja && (!toca || caja.vidazmoPadre !== padre)) {
            caja.remove();
            caja = null;
        }
        if (toca && !caja) {
            caja = window.vidazmoInicio.portada(api(), pag, pag.firstChild, padre);
            caja.vidazmoPadre = padre;
        }
        if (caja) {
            var alto = suya.parentNode.offsetHeight + 'px';
            if (caja.style.getPropertyValue('--barra') !== alto) caja.style.setProperty('--barra', alto);
        }
    }

    /* ---- Filtrar, ordenar y vista: que «atrás» los cierre, en vez de salir de la biblioteca ---- */
    var MENUS = '#filter-popover, #sort-popover, #selectview-popover';
    var menuAbierto = false;
    var menuCerrando = false;
    function menus() {
        var m = document.querySelector(MENUS); // Jellyfin quita el id en cuanto se cierra
        if (menuCerrando || !!m === menuAbierto || !window.vidazmoCapas) return;
        if (!m) {
            menuCerrando = true;
            return window.vidazmoCapas.cerrar();
        }
        menuAbierto = true;
        window.vidazmoCapas.abrir('vidazmo-capa-menu', '', function () {
            menuCerrando = true;
            var fondo = document.querySelector(MENUS.replace(/popover/g, 'popover > .MuiBackdrop-root'));
            if (fondo) fondo.click();
            setTimeout(function () { menuAbierto = menuCerrando = false; pronto(); }, 300);
        }).hidden = true;
    }

    /* ---- Favoritos sin nada: decir cómo se añaden, en vez de una pantalla negra ---- */
    var espera = null;
    function favoritos() {
        var f = document.querySelector('.homePage #favoritesTab');
        if (!f || !/^#\/home.*tab=1/.test(location.hash)) return;
        var aviso = f.querySelector('.vidazmo-vacio');
        if (f.querySelector('.card')) {
            if (aviso) aviso.remove();
        } else if (!aviso && !espera) {
            espera = setTimeout(function () {
                espera = null;
                if (!f.isConnected || f.querySelector('.card, .vidazmo-vacio')) return;
                var v = el('div', 'vidazmo-vacio');
                v.appendChild(icono('favorite_border'));
                v.appendChild(el('h2', '', 'Aún no tienes favoritos'));
                v.appendChild(el('p', '', 'Toca el corazón en una película o serie para guardarla aquí.'));
                f.appendChild(v);
            }, 1500);
        }
    }

    /* ---- Arranque ---- */
    var pendiente = false;
    function pronto() {
        if (pendiente) return;
        pendiente = true;
        requestAnimationFrame(function () {
            pendiente = false;
            try {
                ponerBarra();
                favoritos();
                menus();
                if (!/^#\/video/.test(location.hash)) pagina();
            } catch (e) { console.debug('Vidazmo', e); }
        });
    }

    // Con el teclado abierto, la barra solo estorba
    function escribe(e) {
        var t = e.target;
        return !!t && t.matches && t.matches('textarea, input:not([type=checkbox]):not([type=radio]):not([type=range]):not([type=button])');
    }
    // Al cerrarlo con «atrás» el campo sigue elegido: se mira cuánta pantalla queda
    var entera = 0;
    var ancho = 0;
    function teclado() {
        var alto = window.visualViewport ? visualViewport.height * visualViewport.scale : window.innerHeight;
        if (ancho !== window.innerWidth) { ancho = window.innerWidth; entera = 0; }
        entera = Math.max(entera, alto);
        raiz.classList.toggle('vidazmo-escribiendo', escribe({ target: document.activeElement }) && alto < entera - 140);
    }
    document.addEventListener('focusin', teclado);
    document.addEventListener('focusout', function () { setTimeout(teclado, 0); });
    (window.visualViewport || window).addEventListener('resize', teclado);
    window.addEventListener('hashchange', pronto);
    window.addEventListener('resize', pronto);
    document.addEventListener('DOMContentLoaded', function () {
        pronto();
        teclado();
        new MutationObserver(pronto).observe(document.body, { childList: true, subtree: true, attributes: true, attributeFilter: ['disabled', 'id'] });
    });
})();
