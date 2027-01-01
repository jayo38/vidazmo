/* Páginas de biblioteca (Películas, Series…) y barra inferior del móvil, en vez del menú lateral.
   Se añade por encima de lo de Jellyfin. Si algo falla, queda lo oficial. */
(function () {
    'use strict';
    var raiz = document.documentElement;
    var barra = null;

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
    // Propia, colgada del inicio de Jellyfin: así tiene dirección, y «atrás» y recargar funcionan
    var PAGINA = '#/home?bibliotecas=1';
    function enPagina() { return /^#\/home\?(.*&)?bibliotecas=1/.test(location.hash); }

    // Dibujos de línea; el de la pestaña abierta se rellena. «hueco» es lo que queda del color del fondo
    var BOTONES = [
        { texto: 'Inicio', dibujo: '<path d="M3.6 10.6 12 3.6l8.4 7v8.6a1.4 1.4 0 0 1-1.4 1.4h-4.4v-6h-5.2v6H5a1.4 1.4 0 0 1-1.4-1.4z"/>', a: '#/home', es: function (h) { return /^#\/home/.test(h) && !/tab=1|bibliotecas=1/.test(h); } },
        { texto: 'Bibliotecas', dibujo: '<rect x="3.6" y="8.8" width="16.8" height="11.8" rx="2.2"/><path d="M5.8 5.9h12.4M8.4 3h7.2"/><path class="hueco" d="m10.3 11.9 4.6 2.8-4.6 2.8z"/>', a: PAGINA, exacta: enPagina, es: function (h) { return enPagina() || (/[?&](topParentId|parentId)=/i.test(h) && !/^#\/(details|search)/.test(h)); } },
        { texto: 'Buscar', dibujo: '<circle cx="10.6" cy="10.6" r="6.8"/><path d="m15.7 15.7 4.9 4.9"/>', a: '#/search', es: function (h) { return /^#\/search/.test(h); } },
        { texto: 'Favoritos', dibujo: '<path d="M12 20.4S3.4 15.6 3.4 9.3A4.8 4.8 0 0 1 12 6.4a4.8 4.8 0 0 1 8.6 2.9c0 6.3-8.6 11.1-8.6 11.1z"/>', a: '#/home?tab=1', es: function (h) { return /^#\/home.*tab=1/.test(h); } }
    ];

    function ponerBarra() {
        var hace = !!api() && !raiz.classList.contains('layout-tv') && !!location.hash && !SIN_BARRA.test(location.hash);
        if (raiz.classList.contains('vidazmo-con-nav') !== hace) raiz.classList.toggle('vidazmo-con-nav', hace);
        if (!hace) return;
        if (!barra) {
            barra = el('nav', 'vidazmo-nav');
            barra.setAttribute('aria-label', 'Principal');
            BOTONES.forEach(function (d) {
                var b = el('a', 'vidazmo-nav-boton');
                b.draggable = false;
                b.href = d.a;
                b.innerHTML = '<svg viewBox="0 0 24 24" aria-hidden="true">' + d.dibujo + '</svg>';
                b.appendChild(el('span', '', d.texto));
                b.addEventListener('click', function (e) {
                    if (!(d.exacta ? d.exacta() : d.es(location.hash))) return; // enlace normal
                    e.preventDefault();
                    window.scrollTo({ top: 0, behavior: 'smooth' }); // ya estamos ahí: arriba del todo
                });
                barra.appendChild(b);
            });
        }
        if (!barra.isConnected) document.body.appendChild(barra);
        BOTONES.forEach(function (d, n) {
            var b = barra.children[n];
            var activo = d.es(location.hash);
            if (activo === b.hasAttribute('aria-current')) return;
            if (activo) b.setAttribute('aria-current', 'page'); else b.removeAttribute('aria-current');
        });
    }

    /* ---- Bibliotecas: su pantalla ---- */
    function ruta(v) {
        var pagina = { movies: 'movies', tvshows: 'tv', music: 'music', livetv: 'livetv', homevideos: 'homevideos', musicvideos: 'musicvideos', books: 'books', boxsets: 'boxsets', playlists: 'playlists' }[v.CollectionType];
        if (pagina) return '#/' + pagina + '?topParentId=' + v.Id + '&collectionType=' + v.CollectionType;
        return '#/mixed?topParentId=' + v.Id + '&collectionType=' + (v.CollectionType || 'unknown');
    }

    var vistas = null; // lo último que se vio, para pintar sin esperar
    var deQuien = '';
    var dentro = false;

    function cuantas(v, t) {
        var que = { movies: ['Movie', 'película', 'películas'], tvshows: ['Series', 'serie', 'series'], music: ['MusicAlbum', 'disco', 'discos'], books: ['Book', 'libro', 'libros'], boxsets: ['BoxSet', 'colección', 'colecciones'], playlists: ['Playlist', 'lista', 'listas'] }[v.CollectionType];
        var a = api();
        if (!que || !a) return;
        a.getItems(a.getCurrentUserId(), { ParentId: v.Id, IncludeItemTypes: que[0], Recursive: true, Limit: 0 }).then(function (r) {
            var n = r.TotalRecordCount;
            v.vidazmoCuantas = n ? n + ' ' + que[n === 1 ? 1 : 2] : 'Vacía';
            t.textContent = v.vidazmoCuantas;
        }).catch(function () { /* se queda sin número */ });
    }

    function pintarBibliotecas(p) {
        var c = p.lastChild;
        var a = api();
        c.textContent = '';
        c.classList.toggle('vidazmo-biblios-muchas', vistas.length > 4);
        if (!vistas.length) c.appendChild(el('p', '', 'No tienes ninguna biblioteca. Pídele acceso a quien lleva el servidor.'));
        vistas.forEach(function (v) {
            var t = el('a', 'vidazmo-biblios-una');
            t.draggable = false;
            // El enlace que ya usa Jellyfin en su menú, si está; si no, el equivalente
            var suyo = document.querySelector('.MuiDrawer-root a[href*="' + v.Id + '"], .vidazmo-pastillas a[href*="' + v.Id + '"]');
            t.href = suyo ? suyo.getAttribute('href') : ruta(v);
            var f = el('span', 'vidazmo-biblios-una-foto');
            var tag = v.ImageTags && v.ImageTags.Primary;
            f.appendChild(icono({ movies: 'movie', tvshows: 'tv', music: 'music_note', books: 'book', livetv: 'live_tv', playlists: 'playlist_play' }[v.CollectionType] || 'video_library'));
            if (tag) {
                var i = el('img');
                i.alt = '';
                i.src = a.getScaledImageUrl(v.Id, { type: 'Primary', tag: tag, maxWidth: 960, quality: 85 });
                i.onerror = function () { i.remove(); };
                f.appendChild(i);
            }
            t.appendChild(f);
            t.appendChild(el('strong', '', v.Name));
            var n = el('small', '', v.vidazmoCuantas || '\u00a0');
            t.appendChild(n);
            c.appendChild(t);
            cuantas(v, n);
        });
    }

    function bibliotecas() {
        var a = api();
        var esta = !!a && enPagina() && !raiz.classList.contains('layout-tv');
        if (raiz.classList.contains('vidazmo-en-bibliotecas') !== esta) raiz.classList.toggle('vidazmo-en-bibliotecas', esta);
        if (!esta) { dentro = false; return; }
        var todas = document.querySelectorAll('.homePage');
        var casa = todas[todas.length - 1];
        if (!casa) return;
        var id = a.getCurrentUserId();
        if (deQuien !== id) { deQuien = id; vistas = null; dentro = false; }
        var p = casa.querySelector('.vidazmo-pantalla-biblios');
        if (!p) {
            p = el('div', 'vidazmo-pantalla-biblios');
            p.appendChild(el('h1', '', 'Bibliotecas'));
            p.appendChild(el('div', 'vidazmo-biblios-rejilla'));
            casa.appendChild(p);
            if (vistas) pintarBibliotecas(p);
        }
        if (dentro) return;
        dentro = true;
        window.scrollTo(0, 0);
        a.getUserViews({}, id).then(function (r) {
            if (deQuien !== id) return;
            function firma(l) { return JSON.stringify((l || []).map(function (v) { return [v.Id, v.Name, (v.ImageTags || {}).Primary]; })); }
            if (vistas && firma(vistas) === firma(r.Items)) {
                // Lo mismo que antes: solo se ponen al día los números
                p.querySelectorAll('small').forEach(function (n, i) { cuantas(vistas[i], n); });
                return;
            }
            vistas = r.Items;
            if (p.isConnected) pintarBibliotecas(p);
        }).catch(function (e) {
            console.debug('Vidazmo', e);
            if (!vistas) p.lastChild.textContent = 'No se han podido cargar. Desliza hacia abajo para probar otra vez.';
            dentro = false;
        });
    }

    /* Jellyfin cierra la app con «atrás» en todo lo que cuelga del inicio. En las otras pestañas, mejor volver a Inicio.
       Las capas de mando.js ponen lo suyo encima y lo quitan al cerrarse: se vuelve a poner en la siguiente revisión */
    function alInicio() { location.hash = '#/home'; }
    function unPaso() { history.back(); }
    function atras() {
        // Buscar dentro de una biblioteca no es la pestaña: de ahí se vuelve a la biblioteca
        var busca = raiz.classList.contains('vidazmo-con-nav') && /^#\/search/.test(location.hash) && !/[?&]parentId=/i.test(location.hash);
        raiz.classList.toggle('vidazmo-en-buscar', busca);
        var n = window.NavigationHelper;
        if (!n) return;
        var toca = busca || (raiz.classList.contains('vidazmo-con-nav') && (enPagina() || /^#\/home.*tab=1/.test(location.hash)));
        var suyo = Object.prototype.hasOwnProperty.call(n, 'goBack');
        // Jellyfin no sabe que está en una página de Enhanced (Solicitudes): cree seguir en el inicio y cerraba la app
        var hace = document.querySelector('[id^="je-"][id$="-page"]:not(.hide)') ? unPaso : toca ? alInicio : null;
        if (hace && (!suyo || n.goBack === alInicio || n.goBack === unPaso)) n.goBack = hace;
        else if (!hace && suyo && (n.goBack === alInicio || n.goBack === unPaso)) delete n.goBack;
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

        // 3 puntos: varias a la vez. En la vista de lista Jellyfin no deja seleccionar
        var varias = suya.querySelector('.vidazmo-biblio-varias');
        var sirve = /^#\/(movies|tv)\b/.test(location.hash) && !!(pag && pag.querySelector('.itemsContainer .card[data-id]'));
        if (varias && !sirve) varias.remove();
        if (!varias && sirve) {
            varias = el('button', 'vidazmo-biblio-varias');
            varias.type = 'button';
            varias.setAttribute('aria-label', 'Más opciones');
            varias.appendChild(icono('more_vert'));
            varias.addEventListener('click', menuVarias);
            suya.appendChild(varias);
        }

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

    /* ---- Varias a la vez: la selección de Jellyfin, sin tener que saber que se abre dejando pulsado un cartel ---- */
    window.vidazmoVarias = true; // para administrar.js
    function menuVarias() {
        var fondo = window.vidazmoCapas.abrir('vidazmo-hoja', 'Varias a la vez');
        fondo.addEventListener('click', function (e) { if (e.target === fondo) window.vidazmoCapas.cerrar(); });
        var caja = el('div', 'vidazmo-hoja-caja');
        caja.appendChild(el('h2', '', 'Varias a la vez'));
        [
            ['check_box', 'Seleccionar varias', 'Toca las que quieras y luego «Opciones»: añadir a una lista, marcar como vistas…', false],
            ['select_all', 'Seleccionar todas', 'Las de esta página', true]
        ].forEach(function (x) {
            var b = el('button', 'vidazmo-opcion');
            b.type = 'button';
            b.appendChild(icono(x[0]));
            var t = el('span', 'vidazmo-texto', x[1]);
            t.appendChild(el('small', '', x[2]));
            b.appendChild(t);
            b.addEventListener('click', function () { window.vidazmoCapas.cerrar(function () { seleccionar(x[3]); }); });
            caja.appendChild(b);
        });
        fondo.appendChild(caja);
        caja.querySelector('button').focus({ preventScroll: true });
    }

    /* Jellyfin solo la empieza dejando pulsado un cartel, y lo marca. Con uno de mentira empieza sin nada marcado */
    function seleccionar(todas) {
        var zona = [].filter.call(document.querySelectorAll('.libraryPage .itemsContainer'), function (z) { return z.offsetWidth && z.querySelector('.card[data-id]'); })[0];
        if (!zona) return;
        var falsa = el('div', 'card');
        falsa.style.display = 'none';
        zona.appendChild(falsa);
        // Con ratón tarda medio segundo, y moverlo la anularía
        var quieto = ['mousemove', 'mouseup', 'mouseleave'];
        function parar(e) { e.stopPropagation(); }
        quieto.forEach(function (t) { window.addEventListener(t, parar, true); });
        ['mousedown', 'contextmenu'].forEach(function (t) { falsa.dispatchEvent(new MouseEvent(t, { bubbles: true, cancelable: true })); });
        var veces = 0;
        var mirar = setInterval(function () {
            var ya = document.querySelector('.selectionCommandsPanel');
            if (!ya && ++veces < 60) return;
            clearInterval(mirar);
            falsa.remove();
            quieto.forEach(function (t) { window.removeEventListener(t, parar, true); });
            if (!ya) return;
            if (todas) zona.querySelectorAll('.chkItemSelect').forEach(marcar);
            var arriba = zona.getBoundingClientRect().top - ya.offsetHeight - 12;
            if (arriba > 0) window.scrollBy({ top: arriba });
        }, 50);
    }

    function marcar(c) {
        c.checked = true;
        c.dispatchEvent(new Event('change', { bubbles: true }));
    }

    // Sin nada marcado, Jellyfin cree que no se está seleccionando y abriría la película
    document.addEventListener('click', function (e) {
        var p = e.target.closest && e.target.closest('.itemSelectionPanel');
        var cuantas = document.querySelector('.itemSelectionCount');
        if (!p || !cuantas || cuantas.textContent) return;
        e.preventDefault();
        e.stopPropagation();
        setTimeout(function () { marcar(p.querySelector('.chkItemSelect')); }, 0); // lo anterior desmarca la casilla al acabar
    }, true);

    /* Sus opciones son un menú de Jellyfin, que lleva su propio «atrás»: antes se quita el nuestro. 1: quitado; 2: menú abierto; 3: recién cerrado */
    var suelta = 0;
    var SELECCION = '.selectionCommandsPanel';
    document.addEventListener('click', function (e) {
        var b = e.target.closest && e.target.closest('.btnSelectionPanelOptions');
        if (!b || !ajena || ajena.es !== SELECCION) return;
        e.preventDefault();
        e.stopPropagation();
        if (suelta) return;
        suelta = 1;
        setTimeout(function () { if (suelta === 1) suelta = 0; }, 10000); // si el menú no llega
        window.vidazmoCapas.cerrar(function () { ajena = null; ajenaCerrando = false; b.click(); });
    }, true);

    /* ---- Ventanas que no son nuestras: que «atrás» las cierre, en vez de salir de la página ---- */
    var MENUS = '#filter-popover, #sort-popover, #selectview-popover';
    var AJENAS = [
        { es: SELECCION, sola: function () { return suelta > 0; }, cerrar: function () {
            var x = !suelta && document.querySelector('.btnCloseSelectionPanel');
            if (x) x.click();
        } },
        // Filtrar, ordenar y vista
        { es: MENUS, cerrar: function () {
            var fondo = document.querySelector(MENUS.replace(/popover/g, 'popover > .MuiBackdrop-root'));
            if (fondo) fondo.click();
        } },
        // El panel de Jellyfin Enhanced. Las versiones nuevas ya lo hacen solas, y dejan su marca en el historial
        { es: '#jellyfin-enhanced-panel', sola: function () { return !!(history.state && history.state.jeSettings); }, cerrar: function () {
            var x = document.getElementById('closeSettingsPanel');
            if (x) x.click();
        } },
        // El tráiler de YouTube mientras carga, o si no llega a empezar. Al empezar, Jellyfin pasa a su página de vídeo
        { es: '.youtubePlayerContainer.onTop', cerrar: function () {
            var t = document.querySelector('.youtubePlayerContainer');
            if (enVideo) return history.back(); // se vuelve del tráiler: falta nuestro paso
            if (!t) return;
            t.remove();
            document.body.classList.remove('hide-scroll');
            if (window.Dashboard && window.Dashboard.hideLoadingMsg) window.Dashboard.hideLoadingMsg();
        } }
    ];
    var ajena = null;
    var ajenaCerrando = false;
    var enVideo = false;
    function ajenas() {
        var menu = suelta && document.querySelector('.actionSheet');
        if (menu) suelta = 2;
        else if (suelta === 2) {
            suelta = 3; // lo elegido puede abrir otra ventana de Jellyfin: un momento, para no ponernos en medio
            setTimeout(function () { suelta = 0; pronto(); }, 600);
        }
        if (ajenaCerrando || !window.vidazmoCapas) return;
        if (/^#\/video/.test(location.hash)) { enVideo = !!ajena; return; }
        if (ajena) {
            if (document.querySelector(ajena.es)) return; // Jellyfin quita el id en cuanto se cierra
            ajenaCerrando = true;
            return window.vidazmoCapas.cerrar();
        }
        ajena = AJENAS.filter(function (v) { return document.querySelector(v.es) && !(v.sola && v.sola()); })[0] || null;
        if (!ajena) return;
        window.vidazmoCapas.abrir('vidazmo-capa-menu', '', function () {
            ajenaCerrando = true;
            ajena.cerrar();
            if (suelta) return;
            setTimeout(function () { ajena = null; ajenaCerrando = enVideo = false; pronto(); }, 300);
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
                bibliotecas();
                atras();
                favoritos();
                ajenas();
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
