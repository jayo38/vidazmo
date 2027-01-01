/* Buscar: las sugerencias, con su cartel, se quitan en cuanto se escribe, y el campo se completa con títulos que sí están.
   Los resultados y la búsqueda son los de Jellyfin. En la tele no hace nada. */
(function () {
    'use strict';
    var raiz = document.documentElement;

    function el(tipo, clase, texto) {
        var e = document.createElement(tipo);
        if (clase) e.className = clase;
        if (texto) e.textContent = texto;
        return e;
    }

    /* ---- Sugerencias con cartel ---- */
    function carteles(lista) {
        if (lista.querySelector('.vidazmo-sug')) return;
        var enlaces = Array.from(lista.querySelectorAll('.searchSuggestionsList a')).filter(function (a) { return /[?&]id=[0-9a-f-]+/i.test(a.getAttribute('href')); });
        if (!enlaces.length) return;
        // Va dentro de lo de Jellyfin para irse con ello
        var g = el('div', 'vidazmo-sug padded-left padded-right');
        enlaces.slice(0, 18).forEach(function (a) {
            var b = el('a', 'vidazmo-sug-uno');
            b.href = a.getAttribute('href');
            var c = el('span', 'vidazmo-sug-cartel');
            var i = el('img');
            i.alt = '';
            i.loading = 'lazy';
            i.decoding = 'async';
            i.addEventListener('error', function () { c.textContent = a.textContent; c.classList.add('vidazmo-sug-sin'); });
            i.src = window.ApiClient.getUrl('Items/' + /[?&]id=([0-9a-f-]+)/i.exec(b.href)[1] + '/Images/Primary', { fillWidth: 300, fillHeight: 450, quality: 85 });
            c.appendChild(i);
            b.appendChild(c);
            b.appendChild(el('span', 'vidazmo-sug-nombre', a.textContent));
            g.appendChild(b);
        });
        lista.appendChild(g);
        lista.classList.add('vidazmo-con-carteles');
    }

    /* ---- Completar lo que se escribe ---- */
    function llano(t) { return t.toLowerCase().normalize('NFD').replace(/[\u0300-\u036f]/g, ''); }

    /* Jellyfin lleva la cuenta del campo: hay que avisarle como si se hubiera tecleado */
    function escribir(campo, texto) {
        Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set.call(campo, texto);
        campo.dispatchEvent(new Event('input', { bubbles: true }));
    }

    function completar(pagina, campo) {
        var caja = el('div', 'vidazmo-completar');
        caja.hidden = true;
        campo.closest('.searchFields').appendChild(caja);
        // La continuación en gris, detrás del cursor
        var sombra = el('div', 'vidazmo-sombra');
        sombra.setAttribute('aria-hidden', 'true');
        var antes = el('span');
        var resto = el('b');
        sombra.appendChild(antes);
        sombra.appendChild(resto);
        campo.parentNode.appendChild(sombra);

        var titulos = [];
        var turno = 0;
        var espera;
        var elegido = '';

        /* ---- Resultados de Seerr debajo del buscador normal (cuando Solicitudes propias está activo) ---- */
        var seerrWrap = el('section', 'vidazmo-buscar-seerr padded-left padded-right');
        seerrWrap.hidden = true;
        var esperaSeerr;
        var turnoSeerr = 0;

        function colocarSeerr() {
            var destino = pagina.querySelector('.searchResults') || pagina.querySelector('.padded-bottom-page') || pagina;
            if (seerrWrap.parentNode !== destino) destino.appendChild(seerrWrap);
        }

        function pintarSeerr(lista, consulta) {
            colocarSeerr();
            seerrWrap.textContent = '';
            if (!lista || !lista.length) {
                seerrWrap.hidden = true;
                return;
            }
            var cab = el('div', 'vidazmo-buscar-seerr-cab');
            cab.appendChild(el('h2', 'sectionTitle', 'Solicitar'));
            var verMas = el('button', 'vidazmo-buscar-seerr-todo', 'Abrir Solicitudes');
            verMas.type = 'button';
            verMas.addEventListener('click', function () {
                if (window.vidazmoSolicitudes) window.vidazmoSolicitudes.abrir();
            });
            cab.appendChild(verMas);
            seerrWrap.appendChild(cab);

            var tira = el('div', 'vidazmo-buscar-seerr-tira');
            lista.slice(0, 12).forEach(function (r) {
                var card = el('article', 'vidazmo-buscar-seerr-card');
                var poster = el('div', 'vidazmo-buscar-seerr-poster');
                if (r.poster) {
                    var img = el('img');
                    img.src = r.poster;
                    img.alt = r.titulo;
                    img.loading = 'lazy';
                    poster.appendChild(img);
                } else {
                    var ico = el('span', 'material-icons ' + (r.tipo === 'person' ? 'person' : r.tipo === 'tv' ? 'tv' : 'movie'));
                    ico.setAttribute('aria-hidden', 'true');
                    poster.appendChild(ico);
                }
                if (r.tipo === 'person') poster.classList.add('persona');
                card.appendChild(poster);
                card.appendChild(el('strong', 'vidazmo-buscar-seerr-titulo', r.titulo));
                var metaTxt = r.tipo === 'person' ? 'Actor / Persona' : ((r.tipo === 'tv' ? 'Serie' : 'Película') + (r.anio ? ' · ' + r.anio : ''));
                card.appendChild(el('span', 'vidazmo-buscar-seerr-meta', metaTxt));

                var btn = el('button', 'vidazmo-buscar-seerr-btn');
                btn.type = 'button';
                if (r.tipo === 'person') {
                    btn.textContent = 'Filmografía';
                    btn.addEventListener('click', function () {
                        if (window.vidazmoSolicitudes && window.vidazmoSolicitudes.persona) {
                            window.vidazmoSolicitudes.persona(r.id, r.titulo);
                        }
                    });
                } else if (r.estadoMedia === 5 && r.tipo === 'movie') {
                    btn.textContent = 'Disponible';
                    btn.disabled = true;
                    btn.classList.add('hecha');
                } else if (r.estadoMedia === 2 || r.estadoMedia === 3 || r.estadoMedia === 4) {
                    btn.textContent = r.estadoMedia === 2 ? 'Ya pedida' : 'En curso';
                    btn.disabled = r.tipo === 'movie';
                    btn.classList.add('en-curso');
                } else {
                    btn.textContent = r.estadoMedia === 5 ? 'Otra temp.' : 'Pedir';
                }
                if (r.tipo !== 'person' && !btn.disabled) {
                    btn.addEventListener('click', function () {
                        if (!window.vidazmoSolicitudes || !window.vidazmoSolicitudes.pedir) return;
                        window.vidazmoSolicitudes.pedir({ mediaId: r.id, tipo: r.tipo, titulo: r.titulo }, function () {
                            btn.textContent = 'Pedida';
                            btn.disabled = true;
                            btn.classList.add('en-curso');
                        });
                    });
                }
                card.appendChild(btn);
                tira.appendChild(card);
            });
            seerrWrap.appendChild(tira);
            seerrWrap.hidden = false;
        }

        function buscarSeerr() {
            var t = campo.value.trim();
            if (!t || t.length < 2 || !window.vidazmoSolicitudes || !window.vidazmoSolicitudes.activo()) {
                seerrWrap.hidden = true;
                return;
            }
            var mio = ++turnoSeerr;
            var a = window.ApiClient;
            a.getJSON(a.getUrl('Vidazmo/Solicitudes/Buscar', { q: t })).then(function (res) {
                if (mio !== turnoSeerr) return;
                var lista = (res && res.resultados) || [];
                pintarSeerr(lista, t);
            }).catch(function () {
                if (mio === turnoSeerr) seerrWrap.hidden = true;
            });
        }

        function enteroDe() {
            var t = campo.value;
            if (!t.trim()) return '';
            // Mismo largo: al quitar acentos no cambia el número de letras de un título normal
            return titulos.map(function (x) { return x.n; }).filter(function (n) { return n.length > t.length && llano(n.slice(0, t.length)) === llano(t); })[0] || '';
        }

        function pintar() {
            var t = campo.value;
            var n = enteroDe();
            antes.textContent = n ? t : '';
            resto.textContent = n ? n.slice(t.length) : '';
            // Con el texto más largo que el campo, no cuadraría
            sombra.hidden = !n || campo.scrollWidth > campo.clientWidth + 1;
            caja.textContent = '';
            var salen = titulos.filter(function (x) { return llano(x.n) !== llano(t.trim()); }).slice(0, 8);
            caja.hidden = !t.trim() || t === elegido || !salen.length;
            // Mientras se escribe, solo la lista; los carteles, al buscar o si ningún título encaja (un actor, por ejemplo)
            pagina.classList.toggle('vidazmo-con-lista', !caja.hidden);
            if (caja.hidden) return;
            salen.forEach(function (x) {
                var b = el('button');
                b.type = 'button';
                var c = el('span', 'vidazmo-completar-cartel');
                var i = el('img');
                i.alt = '';
                i.addEventListener('error', function () { i.remove(); });
                i.src = window.ApiClient.getUrl('Items/' + x.id + '/Images/Primary', { fillWidth: 100, fillHeight: 150, quality: 80 });
                c.appendChild(i);
                b.appendChild(c);
                b.appendChild(el('span', '', x.n));
                b.addEventListener('click', function () { location.hash = '#/details?id=' + x.id + '&serverId=' + window.ApiClient.serverId(); });
                caja.appendChild(b);
            });
            var todos = el('button', 'vidazmo-completar-todos', 'Ver todos los resultados');
            todos.type = 'button';
            todos.addEventListener('click', buscarYa);
            caja.appendChild(todos);
        }

        function elegir(x) {
            elegido = x;
            titulos = [];
            clearTimeout(espera);
            turno++;
            escribir(campo, x);
        }

        function buscarYa() {
            elegido = campo.value;
            titulos = [];
            clearTimeout(espera);
            turno++;
            pintar();
            campo.blur();
        }

        function pedir() {
            var t = campo.value.trim();
            var mio = ++turno;
            var a = window.ApiClient;
            var q = { searchTerm: t, IncludeItemTypes: 'Movie,Series', Recursive: true, Limit: 12, EnableImages: false, EnableUserData: false, EnableTotalRecordCount: false };
            var de = /[?&]parentId=([0-9a-f-]+)/i.exec(location.hash);
            if (de) q.ParentId = de[1];
            a.getItems(a.getCurrentUserId(), q).then(function (r) {
                if (mio !== turno) return;
                var l = llano(t);
                function nota(n) { n = llano(n); return n.indexOf(l) === 0 ? 0 : n.indexOf(' ' + l) > 0 ? 1 : 2; }
                titulos = r.Items.map(function (x, i) { return { n: x.Name, id: x.Id, i: i }; })
                    .filter(function (x, i, todos) { return x.n && todos.findIndex(function (y) { return y.n === x.n; }) === i; })
                    .sort(function (x, y) { return nota(x.n) - nota(y.n) || x.i - y.i; });
                pintar();
            }).catch(function () { /* se busca igual, sin completar */ });
        }

        function cambio() {
            var t = campo.value;
            pagina.classList.toggle('vidazmo-escribiendo', !!t.trim());
            clearTimeout(espera);
            clearTimeout(esperaSeerr);
            if (!t.trim() || t.trim().length < 2) {
                turnoSeerr++;
                seerrWrap.hidden = true;
            } else {
                esperaSeerr = setTimeout(buscarSeerr, 450);
            }
            if (t === elegido && t) { pintar(); return; }
            elegido = '';
            if (!t.trim()) { titulos = []; turno++; } else espera = setTimeout(pedir, 150);
            pintar();
        }

        campo.addEventListener('input', cambio);
        campo.addEventListener('keydown', function (e) {
            // Se quita el teclado y la lista, y quedan los resultados
            if (e.key === 'Enter' && !e.isComposing) return buscarYa();
            if ((e.key !== 'Tab' && e.key !== 'ArrowRight') || e.shiftKey || sombra.hidden || campo.selectionStart !== campo.value.length) return;
            var n = enteroDe();
            if (!n) return;
            e.preventDefault();
            elegir(n);
        });
        cambio();
    }

    /* ---- Arranque ---- */
    var pendiente = false;
    function pronto() {
        if (pendiente) return;
        pendiente = true;
        setTimeout(function () {
            pendiente = false;
            if (!/^#\/search/.test(location.hash) || raiz.classList.contains('layout-tv') || !window.ApiClient) return;
            document.querySelectorAll('#searchPage').forEach(function (p) {
                try {
                    var campo = p.querySelector('#searchTextInput');
                    if (campo && !p.querySelector('.vidazmo-completar')) completar(p, campo);
                    var l = p.querySelector('.searchSuggestions');
                    if (l) carteles(l);
                } catch (e) { console.debug('Vidazmo', e); }
            });
        }, 40);
    }
    window.addEventListener('hashchange', pronto);
    function empezar() {
        new MutationObserver(pronto).observe(document.body, { childList: true, subtree: true });
        pronto();
    }
    if (document.body) empezar(); else document.addEventListener('DOMContentLoaded', empezar);
})();
