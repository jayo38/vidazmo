/* Pantalla de inicio de Vidazmo: portada grande, bibliotecas en pastillas y barra que se oscurece poco a poco.
   Se añade por encima de la de Jellyfin. Si algo falla, se quita y queda la oficial. */
(function () {
    'use strict';
    var CUANTAS = 5;
    var CADA = 7000; // lo que dura cada portada
    var GUARDAR = 30 * 60000; // al volver al inicio salen las mismas
    var guardado = null;
    var viendo = false;
    var raiz = document.documentElement;
    var quieto = window.matchMedia && matchMedia('(prefers-reduced-motion: reduce)').matches;

    function el(tipo, clase, texto) {
        var e = document.createElement(tipo);
        if (clase) e.className = clase;
        if (texto) e.textContent = texto;
        return e;
    }

    function boton(clase, icono, texto, accion) {
        var b = el('button', clase);
        b.type = 'button';
        var i = el('span', 'material-icons ' + icono);
        i.setAttribute('aria-hidden', 'true');
        b.appendChild(i);
        b.appendChild(el('span', '', texto));
        b.addEventListener('click', accion);
        return b;
    }

    /* ---- Barra de arriba ---- */
    function barra() {
        var b = document.querySelector('header.MuiAppBar-root');
        // El panel de administración tiene su propia barra y se queda como está
        raiz.classList.toggle('vidazmo-barra', !!b && !/^#\/(dashboard|configurationpage)/.test(location.hash));
        if (b) b.style.setProperty('--vidazmo-bajado', Math.min(1, Math.max(0, window.pageYOffset) / 140).toFixed(3));
    }

    /* ---- Qué sale en la portada ---- */
    function pedir(a, extra) {
        var p = {
            Recursive: true, IncludeItemTypes: 'Movie,Series', ImageTypes: 'Backdrop', IsPlayed: false,
            Fields: 'Overview,Genres', EnableImageTypes: 'Backdrop,Logo', ImageTypeLimit: 1, EnableTotalRecordCount: false
        };
        Object.keys(extra).forEach(function (k) { p[k] = extra[k]; });
        return a.getItems(a.getCurrentUserId(), p).then(function (r) { return r.Items || []; });
    }

    /* Después de ver algo: los mismos títulos con su minuto de ahora, sin los que ya se han terminado */
    function alDia(a, g) {
        var antes = g.lista;
        g.viejo = false;
        g.lista = null;
        g.promesa = pedir(a, { Ids: antes.map(function (x) { return x.Id; }).join(',') }).then(function (r) {
            return antes.map(function (x) { return r.filter(function (y) { return y.Id === x.Id; })[0]; }).filter(Boolean);
        }).catch(function () { return antes; }).then(function (l) { return (g.lista = l); });
    }

    /* Dos de lo último que ha llegado y el resto, al azar entre lo mejor valorado sin ver */
    function elegir(a) {
        var quien = a.serverId() + a.getCurrentUserId();
        if (guardado && guardado.quien === quien && Date.now() - guardado.hora < GUARDAR) {
            if (guardado.lista && guardado.lista.length && guardado.viejo) alDia(a, guardado);
            return guardado.promesa;
        }
        var g = { quien: quien, hora: Date.now(), lista: null };
        g.promesa = Promise.all([
            pedir(a, { SortBy: 'DateCreated', SortOrder: 'Descending', Limit: 12 }),
            pedir(a, { SortBy: 'Random', MinCommunityRating: 7, Limit: 8 })
        ]).then(function (r) {
            var vistos = {};
            g.lista = r[0].slice(0, 2).concat(r[1], r[0].slice(2)).filter(function (x) {
                if (vistos[x.Id] || !(x.BackdropImageTags || []).length) return false;
                return (vistos[x.Id] = true);
            }).slice(0, CUANTAS);
            return g.lista;
        });
        g.promesa.catch(function () { if (guardado === g) guardado = null; });
        guardado = g;
        return g.promesa;
    }

    /* ---- Portada ---- */
    function abrirFicha(x) {
        location.hash = '#/details?id=' + x.Id + '&serverId=' + x.ServerId;
    }

    function reproducir(x) {
        var pm = window.vidazmoReproductor; // lo deja mando.js
        if (!pm) return abrirFicha(x);
        // Se pregunta en el momento por dónde iba. En una serie, Jellyfin elige el capítulo que toca
        var a = window.ApiClient;
        (x.Type === 'Movie' ? a.getItem(a.getCurrentUserId(), x.Id).catch(function () { return x; }) : Promise.resolve(x)).then(function (y) {
            var desde = y.Type === 'Movie' && y.UserData ? y.UserData.PlaybackPositionTicks : 0;
            return pm.play({ ids: [x.Id], serverId: x.ServerId, startPositionTicks: desde || undefined });
        })
            .catch(function (e) { console.debug('Vidazmo', e); });
    }

    function imagen(a, x, tipo, tag, ancho) {
        return a.getScaledImageUrl(x.Id, { type: tipo, tag: tag, maxWidth: ancho, quality: 85 });
    }

    /* «Empezar a ver T1 E1» o «Continuar T1 E4» */
    function capitulo(a, x, texto) {
        a.getNextUpEpisodes({ SeriesId: x.Id, UserId: a.getCurrentUserId(), Limit: 1 }).then(function (r) {
            var e = r.Items && r.Items[0];
            if (!e || !e.IndexNumber || !e.ParentIndexNumber) return;
            var primero = e.IndexNumber === 1 && e.ParentIndexNumber === 1 && !(e.UserData && e.UserData.PlaybackPositionTicks);
            texto.textContent = (primero ? 'Empezar a ver' : 'Continuar') + ' T' + e.ParentIndexNumber + ' E' + e.IndexNumber;
        }).catch(function (e) { console.debug('Vidazmo', e); });
    }

    function lamina(a, x, primera) {
        var l = el('div', 'vidazmo-portada-lamina');
        l.setAttribute('role', 'group');
        l.setAttribute('aria-label', x.Name);
        var alto = Math.min(760, window.innerHeight * .7);
        var ancho = Math.max(window.innerWidth, alto * 16 / 9) * Math.min(2, window.devicePixelRatio || 1);
        var f = el('img', 'vidazmo-portada-fondo');
        f.alt = '';
        f.decoding = 'async';
        if (!primera) f.loading = 'lazy';
        f.onload = function () { f.classList.add('vidazmo-lista'); };
        // De 320 en 320, para que el servidor no guarde una copia por cada móvil
        f.src = imagen(a, x, 'Backdrop', x.BackdropImageTags[0], Math.min(1920, Math.ceil(ancho / 320) * 320));
        f.addEventListener('click', function () { abrirFicha(x); });
        l.appendChild(f);

        var c = el('div', 'vidazmo-portada-texto');
        var titulo = el('h2', 'vidazmo-portada-titulo');
        var logo = x.ImageTags && x.ImageTags.Logo;
        if (logo) {
            var i = el('img');
            i.alt = x.Name;
            i.onerror = function () { titulo.textContent = x.Name; };
            i.src = imagen(a, x, 'Logo', logo, 800);
            titulo.appendChild(i);
        } else {
            titulo.textContent = x.Name;
        }
        c.appendChild(titulo);
        var datos = [x.CommunityRating ? '★ ' + x.CommunityRating.toFixed(1) : '', x.ProductionYear, x.Type === 'Series' ? 'Serie' : 'Película']
            .concat((x.Genres || []).slice(0, 2)).filter(Boolean);
        c.appendChild(el('p', 'vidazmo-portada-datos', datos.join(' · ')));
        if (x.Overview) c.appendChild(el('p', 'vidazmo-portada-sinopsis', x.Overview));
        var b = el('div', 'vidazmo-portada-botones');
        var empezada = x.Type === 'Movie' && x.UserData && x.UserData.PlaybackPositionTicks > 0;
        var ver = boton('vidazmo-portada-ver', 'play_arrow', empezada ? 'Continuar' : 'Empezar a ver', function () { reproducir(x); });
        if (x.Type === 'Series') capitulo(a, x, ver.lastChild);
        b.appendChild(ver);
        b.appendChild(boton('vidazmo-portada-info', 'info_outline', 'Info', function () { abrirFicha(x); }));
        c.appendChild(b);
        l.appendChild(c);
        return l;
    }

    function pintar(a, caja, lista) {
        // scrollX: así Jellyfin no toma el gesto por un cambio de pestaña
        var tira = el('div', 'vidazmo-portada-tira scrollX');
        lista.forEach(function (x, n) { tira.appendChild(lamina(a, x, !n)); });
        caja.appendChild(tira);
        if (lista.length < 2) return;

        var puntos = el('div', 'vidazmo-portada-puntos');
        lista.forEach(function (x, n) {
            var p = el('button');
            p.type = 'button';
            p.setAttribute('aria-label', x.Name);
            p.addEventListener('click', function () { tocado = true; ir(n); });
            puntos.appendChild(p);
        });
        caja.appendChild(puntos);

        var tocado = false; // en cuanto la persona la mueve, deja de pasar sola
        function cual() { return Math.round(tira.scrollLeft / (tira.clientWidth || 1)); }
        function ir(n) {
            var salto = quieto || Math.abs(n - cual()) > 1;
            tira.scrollTo({ left: n * tira.clientWidth, behavior: salto ? 'auto' : 'smooth' });
            if (salto && !quieto && tira.animate) tira.animate([{ opacity: .2 }, { opacity: 1 }], 400);
        }
        function marcar() {
            var n = cual();
            [].forEach.call(puntos.children, function (p, k) {
                if (k === n) p.setAttribute('aria-current', 'true'); else p.removeAttribute('aria-current');
            });
        }
        marcar();
        tira.addEventListener('scroll', marcar, { passive: true });
        // Solo cuenta mover la portada de lado: bajar por la página con el dedo encima, no
        var dedo = null;
        tira.addEventListener('touchstart', function (e) { dedo = e.touches && e.touches[0]; }, { passive: true });
        tira.addEventListener('touchmove', function (e) {
            var t = e.touches && e.touches[0];
            if (dedo && t && Math.abs(t.clientX - dedo.clientX) > 10 + Math.abs(t.clientY - dedo.clientY)) tocado = true;
        }, { passive: true });
        tira.addEventListener('wheel', function (e) { if (Math.abs(e.deltaX) > Math.abs(e.deltaY)) tocado = true; }, { passive: true });
        tira.addEventListener('focusin', function () { tocado = true; });
        if (quieto) return;
        var reloj = setInterval(function () {
            if (tocado || !caja.isConnected) return clearInterval(reloj);
            var r = caja.getBoundingClientRect();
            if (document.hidden || !r.height || r.bottom < r.height / 2) return;
            ir((cual() + 1) % lista.length);
        }, CADA);
    }

    /* ---- Mis bibliotecas, en pastillas ---- */
    function bibliotecas(inicio, caja) {
        var hecha = caja.querySelector('.vidazmo-pastillas');
        var tarjeta = inicio.querySelector('.sections .verticalSection .card[data-type="CollectionFolder"], .sections .verticalSection .card[data-type="UserView"]');
        var seccion = tarjeta && tarjeta.closest('.verticalSection');
        if (!seccion) {
            if (hecha) hecha.remove();
            return;
        }
        if (hecha && hecha.vidazmoDe === tarjeta) return;
        if (hecha) hecha.remove();
        var p = el('nav', 'vidazmo-pastillas scrollX');
        p.setAttribute('aria-label', 'Mis bibliotecas');
        p.vidazmoDe = tarjeta;
        seccion.querySelectorAll('.card').forEach(function (t) {
            var texto = t.querySelector('.cardText');
            var enlace = t.querySelector('a[href]');
            var nombre = texto && texto.textContent.trim();
            if (!nombre) return;
            var b = el(enlace ? 'a' : 'button', '', nombre);
            if (enlace) b.href = enlace.getAttribute('href');
            else b.addEventListener('click', function () { (t.querySelector('.itemAction') || t).click(); });
            p.appendChild(b);
        });
        if (!p.children.length) return;
        caja.insertBefore(p, caja.firstChild);
        seccion.classList.add('vidazmo-bibliotecas');
    }

    // Para otras piezas del inicio
    window.vidazmoInicio = { reproducir: reproducir, abrirFicha: abrirFicha, capitulo: capitulo };

    /* ---- Arranque ---- */
    function montar() {
        if (/^#\/video/.test(location.hash)) { // mientras se ve algo, la página cambia sin parar
            viendo = true;
            return;
        }
        if (viendo) {
            viendo = false;
            if (guardado) guardado.viejo = true;
        }
        barra();
        var inicio = document.querySelector('.homePage #homeTab');
        var secciones = inicio && inicio.querySelector('.sections');
        var a = window.ApiClient;
        if (!secciones || raiz.classList.contains('layout-tv') || !a || !a.getCurrentUserId()) return;
        var caja = inicio.querySelector('.vidazmo-portada');
        if (!caja) {
            caja = el('section', 'vidazmo-portada vidazmo-cargando');
            caja.setAttribute('aria-label', 'Destacado');
            inicio.insertBefore(caja, secciones);
            inicio.classList.add('vidazmo-orden');
            var acabar = function (lista) {
                caja.classList.remove('vidazmo-cargando');
                if (lista.length) pintar(a, caja, lista);
                else caja.classList.add('vidazmo-sin-portada'); // solo las pastillas
            };
            var promesa = elegir(a);
            // Si ya se sabe, se pinta de una vez y al volver atrás no hay salto
            if (guardado.lista) acabar(guardado.lista);
            else promesa.then(acabar, function (e) { console.debug('Vidazmo', e); acabar([]); });
        }
        bibliotecas(inicio, caja);
    }

    var pendiente = false;
    function pronto() {
        if (pendiente) return;
        pendiente = true;
        requestAnimationFrame(function () {
            pendiente = false;
            try { montar(); } catch (e) { console.debug('Vidazmo', e); }
        });
    }

    window.addEventListener('scroll', function () { try { barra(); } catch (e) { console.debug('Vidazmo', e); } }, { passive: true });
    window.addEventListener('hashchange', pronto);
    document.addEventListener('DOMContentLoaded', function () {
        pronto();
        new MutationObserver(pronto).observe(document.body, { childList: true, subtree: true });
    });
})();
