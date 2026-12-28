/* Filas propias del inicio de Vidazmo: tarjeta destacada, Top 10 y «Porque viste X».
   Se colocan en un contenedor hermano justo después de #homeTab .sections. */
(function () {
    'use strict';

    var MAX_FILA = 12;
    var MIN_FILA = 3;
    var GUARDAR = 30 * 60000;
    var cache = null;
    var viendo = false;
    var raiz = document.documentElement;

    function el(tipo, clase, texto) {
        var e = document.createElement(tipo);
        if (clase) e.className = clase;
        if (texto !== undefined && texto !== null && texto !== '') e.textContent = texto;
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

    function abrirFicha(x) {
        if (window.vidazmoInicio && window.vidazmoInicio.abrirFicha) {
            return window.vidazmoInicio.abrirFicha(x);
        }
        location.hash = '#/details?id=' + x.Id + '&serverId=' + x.ServerId;
    }

    function reproducir(x) {
        if (window.vidazmoInicio && window.vidazmoInicio.reproducir) {
            return window.vidazmoInicio.reproducir(x);
        }
        abrirFicha(x);
    }

    function imgUrl(a, x, tipo, tag, ancho) {
        return a.getScaledImageUrl(x.Id, { type: tipo, tag: tag, maxWidth: ancho, quality: 85 });
    }

    function pedir(a, extra) {
        var p = {
            Recursive: true,
            IncludeItemTypes: 'Movie,Series',
            ImageTypeLimit: 1,
            EnableTotalRecordCount: false
        };
        Object.keys(extra).forEach(function (k) { p[k] = extra[k]; });
        return a.getItems(a.getCurrentUserId(), p).then(function (r) { return (r && r.Items) || []; });
    }

    function tieneBackdrop(x) {
        return x && x.BackdropImageTags && x.BackdropImageTags.length > 0;
    }

    function tieneCartel(x) {
        return x && x.ImageTags && x.ImageTags.Primary;
    }

    function estaVisto(x) {
        return !!(x && x.UserData && x.UserData.Played);
    }

    function cargarDatos(a) {
        var quien = a.serverId() + ':' + a.getCurrentUserId();
        if (cache && cache.quien === quien && Date.now() - cache.hora < GUARDAR) {
            return cache.promesa;
        }
        var c = { quien: quien, hora: Date.now(), datos: null };

        // 2 peticiones en paralelo: Top 10 (con backdrop/overview para reutilizar en destacada) y últimos vistos
        var pTop = pedir(a, {
            ImageTypes: 'Primary',
            SortBy: 'CommunityRating,SortName',
            SortOrder: 'Descending',
            MinCommunityRating: 1,
            Limit: 12,
            Fields: 'Genres,Overview',
            EnableImageTypes: 'Primary,Backdrop'
        }).catch(function () { return []; });

        var pVistos = pedir(a, {
            SortBy: 'DatePlayed',
            SortOrder: 'Descending',
            Limit: 8,
            Fields: 'Genres'
        }).catch(function () { return []; });

        c.promesa = Promise.all([pTop, pVistos]).then(function (res) {
            var topBruto = res[0].filter(function (x) {
                return tieneCartel(x) && typeof x.CommunityRating === 'number' && x.CommunityRating > 0;
            });
            var top10 = topBruto.slice(0, 10);

            var baseVisto = res[1].find(function (x) {
                var u = x.UserData;
                var jugado = u && (u.Played || u.LastPlayedDate);
                return jugado && x.Genres && x.Genres.length > 0;
            }) || null;

            var pPorque = baseVisto
                ? pedir(a, {
                    Genres: baseVisto.Genres.slice(0, 3).join('|'),
                    IsPlayed: false,
                    ExcludeItemIds: baseVisto.Id,
                    ImageTypes: 'Primary',
                    SortBy: 'CommunityRating,Random',
                    SortOrder: 'Descending',
                    Limit: MAX_FILA,
                    Fields: 'Genres,Overview',
                    EnableImageTypes: 'Primary,Backdrop'
                }).catch(function () { return []; })
                : Promise.resolve([]);

            return pPorque.then(function (porqueBruto) {
                var porque = porqueBruto.filter(tieneCartel).slice(0, MAX_FILA);

                // Elegir destacada sin petición extra si ya tenemos candidatas sin ver con backdrop y sinopsis
                var topIds = {};
                top10.slice(0, 3).forEach(function (x) { topIds[x.Id] = true; });
                var candidatas = porque.concat(topBruto).filter(function (x) {
                    return !estaVisto(x) && tieneBackdrop(x) && x.Overview && x.Overview.trim();
                });
                var elegida = candidatas.find(function (x) { return !topIds[x.Id]; }) || candidatas[0];

                if (elegida) {
                    c.datos = {
                        destacada: elegida,
                        top10: top10.length >= MIN_FILA ? top10 : [],
                        porqueDe: baseVisto,
                        porque: porque.length >= MIN_FILA ? porque : []
                    };
                    return c.datos;
                }

                // Respaldo (1 sola petición) solo si ninguna candidata previa tenía backdrop y sinopsis
                return pedir(a, {
                    IsPlayed: false,
                    ImageTypes: 'Backdrop',
                    SortBy: 'CommunityRating,Random',
                    SortOrder: 'Descending',
                    Limit: 8,
                    Fields: 'Overview,Genres',
                    EnableImageTypes: 'Backdrop'
                }).catch(function () { return []; }).then(function (extra) {
                    var destacada = extra.find(function (x) {
                        return tieneBackdrop(x) && x.Overview && x.Overview.trim();
                    }) || null;
                    c.datos = {
                        destacada: destacada,
                        top10: top10.length >= MIN_FILA ? top10 : [],
                        porqueDe: baseVisto,
                        porque: porque.length >= MIN_FILA ? porque : []
                    };
                    return c.datos;
                });
            });
        });

        c.promesa.catch(function () { if (cache === c) cache = null; });
        cache = c;
        return c.promesa;
    }

    function tarjetaPoster(a, x, numero) {
        var card = el('div', 'vidazmo-fila-item' + (numero ? ' vidazmo-top-item' : ''));
        card.setAttribute('role', 'listitem');

        if (numero) {
            var num = el('span', 'vidazmo-top-num' + (numero >= 10 ? ' vidazmo-top-num-doble' : ''), String(numero));
            num.setAttribute('aria-hidden', 'true');
            card.appendChild(num);
        }

        var btn = el('button', 'vidazmo-fila-boton');
        btn.type = 'button';
        btn.setAttribute('aria-label', (numero ? numero + '. ' : '') + x.Name);
        btn.addEventListener('click', function () { abrirFicha(x); });

        var marco = el('div', 'vidazmo-fila-cartel');
        var img = el('img');
        img.alt = '';
        img.loading = 'lazy';
        img.decoding = 'async';
        img.src = imgUrl(a, x, 'Primary', x.ImageTags.Primary, 360);
        marco.appendChild(img);

        if (typeof x.CommunityRating === 'number' && x.CommunityRating > 0) {
            marco.appendChild(el('span', 'vidazmo-fila-nota', '★ ' + x.CommunityRating.toFixed(1)));
        }

        btn.appendChild(marco);
        btn.appendChild(el('span', 'vidazmo-fila-titulo', x.Name));
        btn.appendChild(el('span', 'vidazmo-fila-tipo', [x.Type === 'Series' ? 'Serie' : 'Película', x.ProductionYear].filter(Boolean).join(' · ')));
        card.appendChild(btn);
        return card;
    }

    function pintarDestacada(a, x) {
        var sec = el('section', 'vidazmo-fila-seccion vidazmo-destacada-seccion');
        sec.setAttribute('aria-label', 'Recomendado para ti');

        var caja = el('article', 'vidazmo-destacada');

        var media = el('div', 'vidazmo-destacada-media');
        var img = el('img');
        img.alt = '';
        img.loading = 'lazy';
        img.decoding = 'async';
        img.src = imgUrl(a, x, 'Backdrop', x.BackdropImageTags[0], 960);
        media.appendChild(img);
        media.addEventListener('click', function () { abrirFicha(x); });
        caja.appendChild(media);

        var cuerpo = el('div', 'vidazmo-destacada-cuerpo');

        var meta = [
            x.CommunityRating ? '★ ' + x.CommunityRating.toFixed(1) : '',
            x.ProductionYear,
            x.Type === 'Series' ? 'Serie' : 'Película'
        ].concat((x.Genres || []).slice(0, 2)).filter(Boolean);

        if (meta.length) {
            cuerpo.appendChild(el('p', 'vidazmo-destacada-meta', meta.join(' · ')));
        }

        cuerpo.appendChild(el('h3', 'vidazmo-destacada-titulo', x.Name));
        cuerpo.appendChild(el('p', 'vidazmo-destacada-sinopsis', x.Overview));

        var acciones = el('div', 'vidazmo-destacada-acciones');
        var empezada = x.Type === 'Movie' && x.UserData && x.UserData.PlaybackPositionTicks > 0;
        var ver = boton('vidazmo-destacada-ver', 'play_arrow', empezada ? 'Continuar' : 'Empezar a ver', function () {
            reproducir(x);
        });
        if (x.Type === 'Series' && window.vidazmoInicio) window.vidazmoInicio.capitulo(a, x, ver.lastChild);
        acciones.appendChild(ver);
        acciones.appendChild(boton('vidazmo-destacada-info', 'info_outline', 'Info', function () {
            abrirFicha(x);
        }));
        cuerpo.appendChild(acciones);

        caja.appendChild(cuerpo);
        sec.appendChild(caja);
        return sec;
    }

    function pintarFila(a, titulo, items, esTop) {
        var sec = el('section', 'vidazmo-fila-seccion' + (esTop ? ' vidazmo-top-seccion' : ''));
        sec.setAttribute('aria-label', titulo);

        var cab = el('div', 'vidazmo-fila-cabecera');
        cab.appendChild(el('h2', 'vidazmo-fila-encabezado', titulo));
        sec.appendChild(cab);

        // scrollX: así Jellyfin no toma el gesto lateral por un cambio de pestaña
        var tira = el('div', 'vidazmo-fila-tira scrollX' + (esTop ? ' vidazmo-top-tira' : ''));
        tira.setAttribute('role', 'list');
        items.slice(0, MAX_FILA).forEach(function (x, i) {
            tira.appendChild(tarjetaPoster(a, x, esTop ? i + 1 : 0));
        });
        sec.appendChild(tira);
        return sec;
    }

    function pintarTodo(a, contenedor, datos) {
        while (contenedor.firstChild) contenedor.removeChild(contenedor.firstChild);
        if (!datos) return;

        if (datos.destacada) {
            contenedor.appendChild(pintarDestacada(a, datos.destacada));
        }
        if (datos.top10 && datos.top10.length >= MIN_FILA) {
            contenedor.appendChild(pintarFila(a, 'Top 10 de tu servidor', datos.top10, true));
        }
        if (datos.porqueDe && datos.porque && datos.porque.length >= MIN_FILA) {
            contenedor.appendChild(pintarFila(a, 'Porque viste ' + datos.porqueDe.Name, datos.porque, false));
        }
        contenedor.hidden = !contenedor.children.length;
    }

    function montar() {
        if (/^#\/video/.test(location.hash)) {
            viendo = true;
            return;
        }
        // Después de ver algo, «Porque viste…» y lo que queda a medias han cambiado
        if (viendo) {
            viendo = false;
            cache = null;
        }
        var inicio = document.querySelector('.homePage #homeTab');
        var secciones = inicio && inicio.querySelector('.sections');
        var a = window.ApiClient;
        if (!secciones || raiz.classList.contains('layout-tv') || !a || !a.getCurrentUserId()) return;

        var caja = inicio.querySelector(':scope > .vidazmo-filas');
        if (caja) {
            // Mantenerla siempre justo después de .sections
            if (secciones.nextSibling !== caja) {
                secciones.parentNode.insertBefore(caja, secciones.nextSibling);
            }
            return;
        }

        caja = el('div', 'vidazmo-filas');
        caja.hidden = true;
        secciones.parentNode.insertBefore(caja, secciones.nextSibling);

        var promesa = cargarDatos(a);
        if (cache && cache.datos) {
            pintarTodo(a, caja, cache.datos);
        } else {
            promesa.then(function (datos) {
                if (!caja.isConnected) return;
                pintarTodo(a, caja, datos);
            }, function (e) {
                console.debug('Vidazmo filas', e);
            });
        }
    }

    var pendiente = false;
    function pronto() {
        if (pendiente) return;
        pendiente = true;
        requestAnimationFrame(function () {
            pendiente = false;
            try { montar(); } catch (e) { console.debug('Vidazmo filas', e); }
        });
    }

    window.addEventListener('hashchange', pronto);
    document.addEventListener('DOMContentLoaded', function () {
        pronto();
        new MutationObserver(pronto).observe(document.body, { childList: true, subtree: true });
    });
})();
