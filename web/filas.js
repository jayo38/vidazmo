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

    function tarjetaPoster(a, x, numero, fecha) {
        var card = el('div', 'vidazmo-fila-item' + (numero ? ' vidazmo-top-item' : ''));
        card.setAttribute('role', 'listitem');
        card.setAttribute('data-id', x.Id);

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
        btn.appendChild(el('span', 'vidazmo-fila-tipo', fecha || [x.Type === 'Series' ? 'Serie' : 'Película', x.ProductionYear].filter(Boolean).join(' · ')));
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

    function pintarFila(a, titulo, items, esTop, fechas) {
        var sec = el('section', 'vidazmo-fila-seccion' + (esTop ? ' vidazmo-top-seccion' : ''));
        sec.setAttribute('aria-label', titulo);

        var cab = el('div', 'vidazmo-fila-cabecera');
        cab.appendChild(el('h2', 'vidazmo-fila-encabezado', titulo));
        sec.appendChild(cab);

        // scrollX: así Jellyfin no toma el gesto lateral por un cambio de pestaña
        var tira = el('div', 'vidazmo-fila-tira scrollX' + (esTop ? ' vidazmo-top-tira' : ''));
        tira.setAttribute('role', 'list');
        items.forEach(function (x, i) {
            tira.appendChild(tarjetaPoster(a, x, esTop ? i + 1 : 0, fechas && fechas[x.Id]));
        });
        sec.appendChild(tira);
        return sec;
    }

    /* ---- «Se va pronto»: lo que el servidor va a borrar en unos días ---- */
    var seVa = { quien: '', hora: 0, promesa: null, lista: [] };

    function cuando(fecha) {
        if (!fecha) return 'Se va pronto';
        var p = fecha.split('-');
        var hoy = new Date();
        var dias = Math.round((new Date(+p[0], p[1] - 1, +p[2]) - new Date(hoy.getFullYear(), hoy.getMonth(), hoy.getDate())) / 86400000);
        if (dias <= 0) return 'Se va hoy';
        if (dias === 1) return 'Se va mañana';
        return 'Se va el ' + new Date(+p[0], p[1] - 1, +p[2]).toLocaleDateString('es', { day: 'numeric', month: 'long' });
    }

    /* La etiqueta va por CSS con el número de cada película: sale en cualquier tarjeta, la pinte quien la pinte */
    function etiquetas(lista) {
        var s = document.getElementById('vidazmo-seva');
        if (!s) {
            s = el('style');
            s.id = 'vidazmo-seva';
            document.head.appendChild(s);
        }
        var donde = lista.map(function (x) {
            return '.card[data-id="' + x.id + '"] .cardScalable::after,.vidazmo-fila-item[data-id="' + x.id + '"] .vidazmo-fila-cartel::after,.vidazmo-sug-uno[href*="' + x.id + '"] .vidazmo-sug-cartel::after';
        }).join(',');
        var css = donde && donde + '{content:"Se va pronto";position:absolute;z-index:2;left:50%;bottom:0;transform:translateX(-50%);padding:3px 8px;border-radius:4px 4px 0 0;'
            + 'background:#c4161c;color:#fff;font-size:12px;font-weight:700;line-height:1.35;white-space:nowrap;pointer-events:none}';
        if (s.textContent !== css) s.textContent = css;
    }

    /* Devuelve { salva, de: { id: 'Se va el…' }, por: { id: 'borrado', 'peticion' o 'cola' } } y deja puestas las etiquetas */
    function mirarSeVa(nueva) {
        var a = window.ApiClient;
        if (!a || !a.getCurrentUserId()) return Promise.resolve({ de: {}, por: {} });
        var quien = a.serverId() + ':' + a.getCurrentUserId();
        // Otra persona puede haberla salvado: no se guarda más de un minuto
        if (!nueva && seVa.promesa && seVa.quien === quien && Date.now() - seVa.hora < 60000) return seVa.promesa;
        var yo = { quien: quien, hora: Date.now(), lista: [] };
        yo.promesa = a.getJSON(a.getUrl('Vidazmo/SeVa')).catch(function (e) {
            console.debug('Vidazmo', e);
            return { lista: [], salva: true }; // sin saberlo, no se le esconde el corazón a nadie
        }).then(function (r) {
            yo.lista = r.lista.filter(function (x) { return /^[0-9a-f]{32}$/.test(x.id); });
            if (seVa === yo) etiquetas(yo.lista);
            var de = {};
            var por = {};
            yo.lista.forEach(function (x) { de[x.id] = cuando(x.fecha); por[x.id] = x.por; });
            return { salva: r.salva, de: de, por: por };
        });
        seVa = yo;
        return yo.promesa;
    }

    function ponerSeVa(nueva) {
        return mirarSeVa(nueva).then(function (r) {
            var de = r.de;
            var a = window.ApiClient;
            var caja = document.querySelector('.homePage #homeTab > .vidazmo-filas');
            if (!caja) return;
            var ids = seVa.lista.slice(0, 60).map(function (x) { return x.id; }); // ya van por fecha, y al final lo que no tiene
            var firma = JSON.stringify(ids.map(function (i) { return [i, de[i]]; }));
            var hecha = caja.querySelector('.vidazmo-seva-seccion');
            if (hecha && hecha.vidazmoFirma === firma) return;
            return (ids.length ? pedir(a, { Ids: ids.join(',') }) : Promise.resolve([])).then(function (items) {
                if (!caja.isConnected) return;
                caja.querySelectorAll('.vidazmo-seva-seccion').forEach(function (x) { x.remove(); });
                items = items.filter(tieneCartel).sort(function (x, y) { return ids.indexOf(x.Id) - ids.indexOf(y.Id); });
                if (items.length) {
                    var sec = pintarFila(a, 'Se va pronto', items, false, de);
                    sec.classList.add('vidazmo-seva-seccion');
                    sec.vidazmoFirma = firma;
                    caja.insertBefore(sec, caja.firstChild);
                }
                caja.hidden = !caja.children.length;
            });
        }).catch(function (e) { console.debug('Vidazmo filas', e); });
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
        ponerSeVa();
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

    /* Algo ha cambiado: se repinta solo si salen otros títulos o va por otro sitio */
    function firma(d) {
        return d ? JSON.stringify([d.destacada && [d.destacada]].concat([d.top10, d.porque, d.porqueDe && [d.porqueDe]]).map(function (l) {
            return (l || []).map(function (x) {
                var u = x.UserData || {};
                return [x.Id, u.PlaybackPositionTicks, u.UnplayedItemCount];
            });
        })) : '';
    }

    function ponerAlDia() {
        var antes = cache;
        cache = null;
        ponerSeVa(true);
        var a = window.ApiClient;
        var caja = document.querySelector('.homePage #homeTab > .vidazmo-filas');
        if (!caja || !a) return Promise.resolve();
        return cargarDatos(a).then(function (datos) {
            if (caja.isConnected && firma(datos) !== firma(antes && antes.datos)) pintarTodo(a, caja, datos);
        });
    }

    function duracion(ticks) {
        var m = Math.max(1, Math.round(ticks / 600000000));
        return m < 60 ? m + ' min' : Math.floor(m / 60) + ' h' + (m % 60 ? ' ' + m % 60 + ' min' : '');
    }

    /* «Seguir viendo» y «A continuación»: cada capítulo con su propia imagen (Jellyfin repite la de la serie) y, en el
       móvil, grandes y con el texto encima, como Crunchyroll. Se retoca la tarjeta de Jellyfin en vez de hacer otra,
       para que el play y el menú de mantener pulsado sigan igual */
    function tarjetas(fila, cosas, html) {
        var a = window.ApiClient;
        var suya = /videoplayback/.test(fila.getAttribute('data-monitor') || '') && html.indexOf('overflowBackdropCard') >= 0
            && cosas.every(function (x) { return x.Type === 'Episode' || x.Type === 'Movie'; });
        fila.classList.remove('vidazmo-viendo');
        if (!a || !suya || raiz.classList.contains('layout-tv')) return html;
        var movil = matchMedia('(max-width: 899px)').matches;
        var t = document.createElement('template');
        t.innerHTML = html;
        cosas.forEach(function (x) {
            var c = t.content.querySelector('.card[data-id="' + x.Id + '"]');
            var foto = c && c.querySelector('.cardImageContainer');
            if (!foto) return;
            var tag = x.Type === 'Episode' && (x.ImageTags || {}).Primary;
            if (tag) {
                foto.setAttribute('data-src', a.getScaledImageUrl(x.Id, { type: 'Primary', tag: tag, maxWidth: 800, quality: 90 }));
                foto.removeAttribute('data-blurhash');
                foto.classList.add('coveredImage');
            }
            if (!movil) return;
            var u = x.UserData || {};
            var pie = [];
            if (x.Type === 'Episode' && x.IndexNumber != null && x.ParentIndexNumber != null) {
                pie.push(x.ParentIndexNumber ? 'T' + x.ParentIndexNumber + ' E' + x.IndexNumber : 'Especial ' + x.IndexNumber);
            }
            if (u.PlaybackPositionTicks > 0 && x.RunTimeTicks > u.PlaybackPositionTicks) {
                pie.push((x.RunTimeTicks - u.PlaybackPositionTicks < 900000000 ? 'Queda ' : 'Quedan ') + duracion(x.RunTimeTicks - u.PlaybackPositionTicks));
            } else if (x.Type === 'Episode' && x.Name) pie.push(x.Name);
            var linea = c.querySelector('.cardText-secondary') || c.querySelector('.cardText:not(.cardText-first)'); // sin año, Jellyfin la deja sin nombre
            if (!linea || !pie.length) return;
            linea.classList.add('cardText-secondary');
            linea.textContent = pie.join(' · ');
        });
        if (movil) fila.classList.add('vidazmo-viendo');
        return t.innerHTML;
    }
    window.vidazmoFilas = { alDia: ponerAlDia, tarjetas: tarjetas, seVa: mirarSeVa, cuando: cuando };

    var pendiente = false;
    function pronto() {
        if (pendiente) return;
        pendiente = true;
        requestAnimationFrame(function () {
            pendiente = false;
            try { montar(); } catch (e) { console.debug('Vidazmo filas', e); }
        });
    }

    window.addEventListener('hashchange', function () {
        pronto();
        ponerSeVa();
    });
    document.addEventListener('DOMContentLoaded', function () {
        pronto();
        new MutationObserver(pronto).observe(document.body, { childList: true, subtree: true });
    });
})();
