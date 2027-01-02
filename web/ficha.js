/* Página de cada película, serie, temporada y capítulo (#/details).
   Mejora la ficha de Jellyfin sin romper sus controles. Si algo falla, queda la ficha original. */
(function () {
    'use strict';

    var raiz = document.documentElement;
    var hojaActiva = null;
    var viendo = false;
    var pedida = null; // temporada desde la que se va a la serie

    function el(tipo, clase, texto) {
        var e = document.createElement(tipo);
        if (clase) e.className = clase;
        if (texto !== undefined && texto !== null && texto !== '') e.textContent = texto;
        return e;
    }

    function idActual() {
        var m = location.hash.match(/[?&]id=([^&]+)/i);
        return m ? decodeURIComponent(m[1]) : '';
    }

    function paginaActiva() {
        var lista = document.querySelectorAll('.itemDetailPage');
        for (var i = lista.length - 1; i >= 0; i--) {
            if (!lista[i].classList.contains('hide')) return lista[i];
        }
        return null;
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

    function imgUrl(a, id, tipo, tag, ancho) {
        return a.getScaledImageUrl(id, { type: tipo, tag: tag, maxWidth: ancho, quality: 85 });
    }

    function minutos(ticks) {
        if (!ticks) return '';
        var m = Math.round(ticks / 600000000);
        if (m < 1) return '';
        if (m < 60) return m + ' min';
        var h = Math.floor(m / 60);
        var r = m % 60;
        return r ? h + ' h ' + r + ' min' : h + ' h';
    }

    /* ---- Fondo y logo ---- */
    function ponerFondoYLogo(a, pagina, item) {
        var fondo = pagina.querySelector('.itemBackdrop');
        if (fondo) {
            var bgId = null;
            var bgTipo = 'Backdrop';
            var bgTag = null;
            if (item.BackdropImageTags && item.BackdropImageTags.length) {
                bgId = item.Id;
                bgTag = item.BackdropImageTags[0];
            } else if (item.ParentBackdropImageTags && item.ParentBackdropImageTags.length && item.ParentBackdropItemId) {
                bgId = item.ParentBackdropItemId;
                bgTag = item.ParentBackdropImageTags[0];
            } else if (item.ImageTags && item.ImageTags.Primary) {
                bgId = item.Id;
                bgTipo = 'Primary';
                bgTag = item.ImageTags.Primary;
            }
            if (bgId && bgTag) {
                var ancho = Math.min(1920, Math.ceil((window.innerWidth * Math.min(2, window.devicePixelRatio || 1)) / 320) * 320);
                fondo.style.backgroundImage = 'url("' + imgUrl(a, bgId, bgTipo, bgTag, ancho) + '")';
            }
        }

        // Logo en infoWrapper (hermano anterior de nameContainer) para que Jellyfin no lo borre al repintar nameContainer
        var infoWrap = pagina.querySelector('.infoWrapper');
        var nameCont = pagina.querySelector('.nameContainer');
        if (!infoWrap || !nameCont) return;
        infoWrap.querySelectorAll('.vidazmo-ficha-logo').forEach(function (x) { x.remove(); });
        pagina.classList.remove('vidazmo-ficha-con-logo');

        var logoId = null;
        var logoTag = null;
        if (item.ImageTags && item.ImageTags.Logo) {
            logoId = item.Id;
            logoTag = item.ImageTags.Logo;
        } else if (item.ParentLogoImageTag && item.ParentLogoItemId && item.Type === 'Season') {
            logoId = item.ParentLogoItemId;
            logoTag = item.ParentLogoImageTag;
        }
        if (logoId && logoTag) {
            var img = el('img', 'vidazmo-ficha-logo');
            img.alt = item.Name || '';
            img.decoding = 'async';
            img.onload = function () { pagina.classList.add('vidazmo-ficha-con-logo'); };
            img.onerror = function () { img.remove(); pagina.classList.remove('vidazmo-ficha-con-logo'); };
            img.src = imgUrl(a, logoId, 'Logo', logoTag, 700);
            infoWrap.insertBefore(img, nameCont);
        }
    }

    /* ---- Géneros compactos en la cabecera ---- */
    function ponerGeneros(pagina, item) {
        var info = pagina.querySelector('.infoWrapper');
        if (!info) return;
        var vieja = info.querySelector('.vidazmo-ficha-generos');
        if (vieja) vieja.remove();
        pagina.classList.remove('vidazmo-ficha-con-generos');

        var generos = (item.Genres || []).slice(0, 4);
        if (!generos.length) return;
        var caja = el('div', 'vidazmo-ficha-generos');
        generos.forEach(function (g) {
            caja.appendChild(el('span', 'vidazmo-ficha-genero', g));
        });
        info.appendChild(caja);
        pagina.classList.add('vidazmo-ficha-con-generos');
    }

    /* ---- «Se va pronto»: la fecha, para que nadie se lleve la sorpresa ---- */
    function ponerSeVa(pagina, item) {
        if (!window.vidazmoFilas) return;
        window.vidazmoFilas.seVa().then(function (r) {
            if (!pagina.isConnected || pagina.dataset.vidazmoId !== item.Id) return;
            pagina.querySelectorAll('.vidazmo-ficha-seva').forEach(function (x) { x.remove(); });
            var info = pagina.querySelector('.infoWrapper');
            if (!info || !r.de[item.Id]) return;
            var caja = el('p', 'vidazmo-ficha-seva');
            caja.appendChild(el('strong', '', r.de[item.Id]));
            caja.appendChild(el('span', '', r.por[item.Id] === 'cola' ? 'Está apartada para quitarla del servidor.'
                : r.salva && r.por[item.Id] === 'peticion' ? 'Se borrará del servidor. Márcala como favorita para que se quede.' : 'Se borrará del servidor.'));
            info.appendChild(caja);
        });
    }

    /* ---- Texto del botón principal de reproducción ---- */
    function ponerTextoPlay(a, pagina, item, nextUpEp) {
        var btn = pagina.querySelector('.mainDetailButtons .btnPlay');
        var contenido = btn && btn.querySelector('.detailButton-content');
        if (!contenido) return;
        var span = contenido.querySelector('.vidazmo-ficha-play-texto');
        if (!span) {
            span = el('span', 'vidazmo-ficha-play-texto');
            contenido.appendChild(span);
        }

        if (item.Type === 'Series') {
            if (nextUpEp && nextUpEp.ParentIndexNumber && nextUpEp.IndexNumber) {
                var primero = nextUpEp.ParentIndexNumber === 1 && nextUpEp.IndexNumber === 1
                    && !(nextUpEp.UserData && nextUpEp.UserData.PlaybackPositionTicks);
                span.textContent = (primero ? 'Empezar a ver' : 'Continuar')
                    + ' T' + nextUpEp.ParentIndexNumber + ' E' + nextUpEp.IndexNumber;
            } else {
                span.textContent = 'Empezar a ver';
            }
            return;
        }
        if (item.Type === 'Season') {
            span.textContent = 'Ver temporada';
            return;
        }
        var empezada = item.UserData && item.UserData.PlaybackPositionTicks > 0;
        span.textContent = empezada ? 'Continuar' : 'Empezar a ver';
    }

    /* ---- Sinopsis plegable (evitando botones duplicados) ---- */
    function prepararSinopsis(pagina) {
        var ov = pagina.querySelector('.detailSectionContent .overview');
        if (!ov) return;
        pagina.querySelectorAll('.vidazmo-ficha-sinopsis-mas').forEach(function (x) { x.remove(); });
        ov.classList.remove('vidazmo-ficha-sinopsis-plegada');

        if (!ov.textContent || ov.textContent.trim().length < 130) return;
        ov.classList.add('vidazmo-ficha-sinopsis-plegada');

        requestAnimationFrame(function () {
            if (!ov.isConnected) return;
            pagina.querySelectorAll('.vidazmo-ficha-sinopsis-mas').forEach(function (x) { x.remove(); });
            if (ov.scrollHeight <= ov.clientHeight + 4) {
                ov.classList.remove('vidazmo-ficha-sinopsis-plegada');
                return;
            }
            var btn = el('button', 'vidazmo-ficha-sinopsis-mas', 'Ver más');
            btn.type = 'button';
            btn.setAttribute('aria-expanded', 'false');
            btn.addEventListener('click', function () {
                var plegada = ov.classList.toggle('vidazmo-ficha-sinopsis-plegada');
                btn.textContent = plegada ? 'Ver más' : 'Ver menos';
                btn.setAttribute('aria-expanded', plegada ? 'false' : 'true');
            });
            ov.parentNode.insertBefore(btn, ov.nextSibling);
        });
    }

    /* ---- Tráiler: fuera de los botones, justo antes de «También disponible en…» (de Jellyfin Enhanced) o al final ---- */
    function ponerTrailer(pagina) {
        var suyo = pagina.querySelector('.mainDetailButtons .btnPlayTrailer');
        var donde = pagina.querySelector('.detailSectionContent');
        var mio = pagina.querySelector('.vidazmo-ficha-trailer');
        if (!suyo || !donde) return;
        if (suyo.classList.contains('hide')) { if (mio) mio.remove(); return; }
        if (!mio) {
            mio = el('button', 'vidazmo-ficha-trailer');
            mio.type = 'button';
            var ico = el('span', 'material-icons play_circle_outline');
            ico.setAttribute('aria-hidden', 'true');
            mio.appendChild(ico);
            mio.appendChild(el('span', '', 'Ver tráiler'));
            mio.addEventListener('click', function () { pagina.querySelector('.btnPlayTrailer').click(); });
        }
        var otros = donde.querySelector('.streaming-lookup-container');
        if (otros) { if (otros.previousElementSibling !== mio) otros.before(mio); } else if (mio.parentNode !== donde) donde.appendChild(mio);
    }

    /* ---- Descargar, a la vista. Jellyfin solo enseña su botón en los libros ---- */
    function ponerDescargar(a, pagina, item) {
        var botones = pagina.querySelector('.mainDetailButtons');
        var suyo = botones && botones.querySelector('.btnDownload');
        var mio = botones && botones.querySelector('.vidazmo-ficha-descargar');
        if (mio) mio.remove();
        if (!suyo || item.Type === 'Book') return;
        suyo.classList.add('hide');
        var app = window.NativeShell && window.NativeShell.AppHost;
        if (app && app.supports && !app.supports('filedownload')) return;
        var varios = item.Type === 'Series' || item.Type === 'Season';
        (varios ? a.getCurrentUser().then(function (u) { return u.Policy.EnableContentDownloading; }) : Promise.resolve(item.CanDownload)).then(function (si) {
            if (!si || !pagina.isConnected || pagina.dataset.vidazmoId !== item.Id) return;
            botones.querySelectorAll('.vidazmo-ficha-descargar').forEach(function (x) { x.remove(); });
            var b = suyo.cloneNode(true);
            b.classList.remove('btnDownload', 'hide');
            b.classList.add('vidazmo-ficha-descargar');
            b.title = varios ? 'Descargar los capítulos' : 'Descargar';
            b.setAttribute('aria-label', b.title);
            b.addEventListener('click', function () {
                if (varios) descargarTodos(pagina, item);
                else if (b.dataset.estado) window.NativeShell.openDownloadManager();
                else suyo.click();
            });
            botones.insertBefore(b, botones.querySelector('.vidazmo-ficha-btn-pistas, .btnMoreCommands'));
            if (!varios) seguirDescarga(b, item.Id);
        }).catch(function (e) { console.debug('Vidazmo ficha', e); });
    }

    /* En la app, el botón dice cómo va. En un navegador la descarga la lleva él */
    var ESTADOS = { HECHA: 'Ya está descargada', PAUSA: 'Descarga en pausa', ERROR: 'La descarga ha fallado', SIN_RED: 'Sin conexión: sigue sola', ESPERA_WIFI: 'Esperando wifi', SIN_SERVIDOR: 'El servidor no responde: sigue sola' };
    var DIBUJOS = { HECHA: 'download_done', PAUSA: 'pause_circle_outline', ERROR: 'error_outline', SIN_RED: 'cloud_off', ESPERA_WIFI: 'wifi_off', SIN_SERVIDOR: 'cloud_off' };
    function seguirDescarga(b, id) {
        var app = window.VidazmoApp;
        if (!app || !app.descarga) return;
        var ico = b.querySelector('.material-icons');
        var normal = ico.className;
        (function mira() {
            if (!b.isConnected) return;
            if (b.offsetWidth && !document.hidden) {
                var d = JSON.parse(app.descarga(id) || '{}');
                var firma = (d.estado || '') + (d.parte || 0);
                if (b.dataset.firma !== firma) {
                    b.dataset.firma = firma;
                    b.dataset.estado = d.estado || '';
                    var bajando = d.estado === 'BAJANDO';
                    ico.className = bajando ? 'vidazmo-ficha-parte' : d.estado ? 'material-icons ' + (DIBUJOS[d.estado] || 'downloading') : normal;
                    ico.textContent = bajando ? d.parte + ' %' : '';
                    b.title = bajando ? 'Descargando: ' + d.parte + ' %' : d.estado ? ESTADOS[d.estado] || 'En cola' : 'Descargar';
                    b.setAttribute('aria-label', b.title);
                }
            }
            setTimeout(mira, 1000);
        })();
    }

    /* Son muchos: se pregunta. Los baja Jellyfin con la opción de sus 3 puntos */
    function descargarTodos(pagina, item) {
        var seguir = function () {
            raiz.classList.add('vidazmo-menu-oculto');
            pagina.querySelector('.btnMoreCommands').click();
            var hasta = Date.now() + 5000;
            (function busca() {
                var o = document.querySelector('.actionSheet [data-id="downloadall"]');
                if (!o && Date.now() < hasta) return setTimeout(busca, 50);
                if (o) o.click();
                setTimeout(function () { raiz.classList.remove('vidazmo-menu-oculto'); }, 400);
            })();
        };
        var n = item.RecursiveItemCount || item.ChildCount;
        window.vidazmoAdministrar.confirmar('¿Descargar ' + (item.Type === 'Season' ? 'la temporada' : 'la serie entera') + '?',
            (n ? (n === 1 ? 'Es 1 capítulo' : 'Son ' + n + ' capítulos') + '. ' : '') + 'Para uno solo, entra en ese capítulo.', 'Descargar').then(seguir, function () { /* cancelado */ });
    }

    /* ---- Corazón de favoritos: cada uno puede esconderlo, menos quien salva con él lo de «Se va pronto» ---- */
    var corazon = { quien: '', promesa: null };
    function verCorazon(nuevo) {
        var a = window.ApiClient;
        var quien = a.serverId() + a.getCurrentUserId();
        if (corazon.quien !== quien || nuevo) {
            corazon = { quien: quien };
            var mio = corazon;
            mio.promesa = Promise.all([a.getDisplayPreferences('vidazmo', a.getCurrentUserId(), 'vidazmo'), window.vidazmoFilas ? window.vidazmoFilas.seVa() : { salva: true }]).then(function (r) {
                return { escondido: !!r[0].CustomPrefs && r[0].CustomPrefs.sinCorazon === 'true', salva: !!r[1].salva };
            }).catch(function (e) {
                console.debug('Vidazmo ficha', e);
                if (corazon === mio) corazon = { quien: '' };
                return { escondido: false, salva: false };
            });
        }
        return corazon.promesa;
    }

    function esconderCorazon(si) {
        var a = window.ApiClient;
        return a.getDisplayPreferences('vidazmo', a.getCurrentUserId(), 'vidazmo').then(function (p) {
            p.CustomPrefs = p.CustomPrefs || {};
            p.CustomPrefs.sinCorazon = String(!!si);
            return a.updateDisplayPreferences('vidazmo', p, a.getCurrentUserId(), 'vidazmo');
        }).then(function () {
            // Una ficha ya abierta se queda guardada y no se vuelve a pintar
            document.querySelectorAll('.itemDetailPage').forEach(ponerCorazon);
            return verCorazon();
        });
    }

    function ponerCorazon(pagina) {
        // Se mira cada vez: el administrador puede haber elegido ahora a esta cuenta para salvar
        verCorazon(true).then(function (r) { pagina.classList.toggle('vidazmo-ficha-sin-corazon', r.escondido && !r.salva); });
    }

    /* ---- Hoja desde abajo para Vídeo, audio y subtítulos ---- */
    function restaurarPistas() {
        if (!hojaActiva) return;
        var h = hojaActiva;
        hojaActiva = null;
        if (h.marcador && h.marcador.parentNode && h.form) {
            h.marcador.parentNode.insertBefore(h.form, h.marcador);
            h.marcador.remove();
        }
        if (h.capa && h.capa.parentNode && !h.conCapas) {
            h.capa.remove();
        }
    }

    function cerrarPistas() {
        if (!hojaActiva) return;
        if (hojaActiva.conCapas && window.vidazmoCapas && window.vidazmoCapas.cerrar) {
            window.vidazmoCapas.cerrar();
            restaurarPistas();
        } else {
            restaurarPistas();
        }
    }

    function abrirPistas(form) {
        if (hojaActiva) cerrarPistas();
        if (!form || !form.parentNode) return;

        var marcador = document.createComment('vidazmo-ficha-pistas');
        form.parentNode.insertBefore(marcador, form);

        var conCapas = !!(window.vidazmoCapas && window.vidazmoCapas.abrir);
        var capa = conCapas
            ? window.vidazmoCapas.abrir('vidazmo-ficha-hoja', 'Audio y subtítulos', restaurarPistas)
            : el('div', 'vidazmo-ficha-hoja');

        if (!conCapas) {
            capa.setAttribute('role', 'dialog');
            capa.setAttribute('aria-modal', 'true');
            capa.setAttribute('aria-label', 'Audio y subtítulos');
            document.body.appendChild(capa);
        }

        capa.appendChild(form);
        capa.addEventListener('click', function (e) {
            if (e.target === capa) cerrarPistas();
        });

        hojaActiva = { form: form, marcador: marcador, capa: capa, conCapas: conCapas };
    }

    function prepararPistas(pagina) {
        // Si la hoja está abierta ahora mismo, el form está temporalmente en la hoja
        if (hojaActiva) return;
        var form = pagina.querySelector('.trackSelections');
        var botones = pagina.querySelector('.mainDetailButtons');
        if (!form || !botones) return;

        var viejo = botones.querySelector('.vidazmo-ficha-btn-pistas');
        var visibles = form.querySelectorAll('.trackSelectionFieldContainer:not(.hide)');
        var tienePistas = !form.classList.contains('hide') && visibles.length > 0;

        if (!tienePistas) {
            pagina.classList.remove('vidazmo-ficha-pistas-listas');
            if (viejo) viejo.remove();
            return;
        }

        pagina.classList.add('vidazmo-ficha-pistas-listas');

        if (!form.querySelector('.vidazmo-ficha-pistas-cabecera')) {
            var cab = el('div', 'vidazmo-ficha-pistas-cabecera');
            cab.appendChild(el('h3', '', 'Audio y subtítulos'));
            var cerrar = el('button', 'vidazmo-ficha-pistas-cerrar', 'Listo');
            cerrar.type = 'button';
            cerrar.addEventListener('click', cerrarPistas);
            cab.appendChild(cerrar);
            form.insertBefore(cab, form.firstChild);
        }

        if (!viejo) {
            var b = el('button', 'button-flat detailButton vidazmo-ficha-btn-pistas');
            b.type = 'button';
            b.title = 'Audio y subtítulos';
            var cont = el('div', 'detailButton-content');
            var ico = el('span', 'material-icons detailButton-icon subtitles');
            ico.setAttribute('aria-hidden', 'true');
            cont.appendChild(ico);
            cont.appendChild(el('span', 'vidazmo-ficha-btn-pistas-texto', 'Audio y subtítulos'));
            b.appendChild(cont);
            b.addEventListener('click', function () { abrirPistas(form); });
            var mas = botones.querySelector('.btnMoreCommands');
            if (mas) botones.insertBefore(b, mas);
            else botones.appendChild(b);
        }
    }

    /* ---- Temporadas y capítulos (solo en Series) ---- */
    function pintarCapitulo(a, ep) {
        var fila = el('article', 'vidazmo-ficha-ep-fila');
        var arriba = el('div', 'vidazmo-ficha-ep-arriba');

        var thumb = el('button', 'vidazmo-ficha-ep-thumb');
        thumb.type = 'button';
        thumb.setAttribute('aria-label', 'Reproducir ' + (ep.Name || 'capítulo'));
        thumb.addEventListener('click', function () { reproducir(ep); });

        var tag = (ep.ImageTags && ep.ImageTags.Primary) || (ep.BackdropImageTags && ep.BackdropImageTags[0]);
        var tipoImg = (ep.ImageTags && ep.ImageTags.Primary) ? 'Primary' : 'Backdrop';
        if (tag) {
            var img = el('img');
            img.alt = '';
            img.loading = 'lazy';
            img.decoding = 'async';
            img.src = imgUrl(a, ep.Id, tipoImg, tag, 420);
            thumb.appendChild(img);
        }

        var play = el('span', 'material-icons play_arrow vidazmo-ficha-ep-play-ico');
        play.setAttribute('aria-hidden', 'true');
        thumb.appendChild(play);

        var dur = minutos(ep.RunTimeTicks);
        if (dur) thumb.appendChild(el('span', 'vidazmo-ficha-ep-duracion', dur));

        var u = ep.UserData || {};
        if (u.Played) {
            var ok = el('span', 'material-icons check vidazmo-ficha-ep-visto');
            ok.setAttribute('aria-hidden', 'true');
            thumb.appendChild(ok);
        }

        var pct = 0;
        if (u.PlayedPercentage > 0 && u.PlayedPercentage < 100) {
            pct = u.PlayedPercentage;
        } else if (u.PlaybackPositionTicks > 0 && ep.RunTimeTicks > 0) {
            pct = Math.min(100, (u.PlaybackPositionTicks / ep.RunTimeTicks) * 100);
        }
        if (pct > 1 && !u.Played) {
            var prog = el('div', 'vidazmo-ficha-ep-progreso');
            var barra = el('div', 'vidazmo-ficha-ep-progreso-barra');
            barra.style.width = pct.toFixed(1) + '%';
            prog.appendChild(barra);
            thumb.appendChild(prog);
        }
        arriba.appendChild(thumb);

        var datos = el('div', 'vidazmo-ficha-ep-datos');
        datos.addEventListener('click', function () { reproducir(ep); });
        var num = ep.IndexNumber != null ? ep.IndexNumber + '. ' : '';
        datos.appendChild(el('h4', 'vidazmo-ficha-ep-titulo', num + (ep.Name || 'Capítulo')));
        var sub = [];
        if (ep.ParentIndexNumber != null && ep.IndexNumber != null) {
            sub.push('T' + ep.ParentIndexNumber + ' E' + ep.IndexNumber);
        }
        if (dur) sub.push(dur);
        if (sub.length) datos.appendChild(el('p', 'vidazmo-ficha-ep-sub', sub.join(' · ')));
        arriba.appendChild(datos);

        var mas = el('button', 'vidazmo-ficha-ep-mas');
        mas.type = 'button';
        mas.title = 'Detalles del capítulo';
        mas.setAttribute('aria-label', 'Detalles de ' + (ep.Name || 'capítulo'));
        var icoMas = el('span', 'material-icons more_vert');
        icoMas.setAttribute('aria-hidden', 'true');
        mas.appendChild(icoMas);
        mas.addEventListener('click', function () { abrirFicha(ep); });
        arriba.appendChild(mas);

        fila.appendChild(arriba);
        if (ep.Overview) {
            fila.appendChild(el('p', 'vidazmo-ficha-ep-sinopsis', ep.Overview));
        }
        return fila;
    }

    function montarEpisodios(a, pagina, item, nextUpEp) {
        var viejo = pagina.querySelector('.vidazmo-ficha-episodios');
        // La misma serie puesta al día: la lista vieja se queda hasta tener la nueva, para que la página no salte
        if (viejo && viejo.vidazmoDe !== item.Id) {
            viejo.remove();
            viejo = null;
        }
        if (!viejo) pagina.classList.remove('vidazmo-ficha-con-episodios');
        if (item.Type !== 'Series') return;

        var secCont = pagina.querySelector('.detailPageSecondaryContainer');
        if (!secCont) return;

        a.getSeasons(item.Id, { UserId: a.getCurrentUserId(), Fields: 'ItemCounts' }).then(function (r) {
            if (!pagina.isConnected || pagina.dataset.vidazmoId !== item.Id) return;
            var temps = (r && r.Items) || [];
            if (!temps.length) return;

            var sec = el('section', 'vidazmo-ficha-episodios');
            sec.setAttribute('aria-label', 'Capítulos');
            sec.vidazmoDe = item.Id;

            var cab = el('div', 'vidazmo-ficha-ep-cabecera');
            cab.appendChild(el('h2', 'vidazmo-ficha-ep-titulo-sec', temps.length === 1 ? (temps[0].Name || 'Capítulos') : 'Capítulos'));
            var cuenta = el('span', 'vidazmo-ficha-ep-cuenta');
            cab.appendChild(cuenta);
            sec.appendChild(cab);

            var elegida = (pedida && temps.find(function (t) { return t.Id === pedida; }))
                || (nextUpEp && temps.find(function (t) { return t.Id === nextUpEp.SeasonId; }))
                || temps.find(function (t) { return t.IndexNumber > 0; })
                || temps[0];

            pedida = null;

            var listaEl = el('div', 'vidazmo-ficha-ep-lista');
            var epCache = {};

            function cargarTemporada(temp) {
                cuenta.textContent = '';
                sec.vidazmoTemporada = temp.Id;
                var mostrar = function (eps) {
                    if (!sec.isConnected) return;
                    while (listaEl.firstChild) listaEl.removeChild(listaEl.firstChild);
                    cuenta.textContent = eps.length + (eps.length === 1 ? ' capítulo' : ' capítulos');
                    eps.forEach(function (ep) { listaEl.appendChild(pintarCapitulo(a, ep)); });
                    sec.style.minHeight = '';
                };
                if (epCache[temp.Id]) {
                    mostrar(epCache[temp.Id]);
                    return;
                }
                a.getEpisodes(item.Id, {
                    SeasonId: temp.Id,
                    UserId: a.getCurrentUserId(),
                    Fields: 'Overview,UserData'
                }).then(function (er) {
                    var eps = (er && er.Items) || [];
                    epCache[temp.Id] = eps;
                    mostrar(eps);
                }).catch(function (e) { console.debug('Vidazmo ficha eps', e); });
            }

            if (temps.length >= 2 && temps.length <= 4) {
                var barraT = el('div', 'vidazmo-ficha-temp-pastillas scrollX');
                temps.forEach(function (t) {
                    var b = el('button', 'vidazmo-ficha-temp-pastilla', t.Name || ('Temporada ' + t.IndexNumber));
                    b.type = 'button';
                    b.setAttribute('aria-pressed', t.Id === elegida.Id ? 'true' : 'false');
                    b.addEventListener('click', function () {
                        [].forEach.call(barraT.children, function (x) { x.setAttribute('aria-pressed', 'false'); });
                        b.setAttribute('aria-pressed', 'true');
                        cargarTemporada(t);
                    });
                    barraT.appendChild(b);
                });
                sec.appendChild(barraT);
            } else if (temps.length > 4) {
                var sel = el('select', 'vidazmo-ficha-temp-select');
                sel.setAttribute('aria-label', 'Elegir temporada');
                temps.forEach(function (t) {
                    var opt = el('option', '', t.Name || ('Temporada ' + t.IndexNumber));
                    opt.value = t.Id;
                    if (t.Id === elegida.Id) opt.selected = true;
                    sel.appendChild(opt);
                });
                sel.addEventListener('change', function () {
                    var t = temps.find(function (x) { return x.Id === sel.value; });
                    if (t) cargarTemporada(t);
                });
                sec.appendChild(sel);
            }

            sec.appendChild(listaEl);
            if (viejo) {
                sec.style.minHeight = viejo.offsetHeight + 'px';
                viejo.remove();
            }
            secCont.insertBefore(sec, secCont.firstChild);
            pagina.classList.add('vidazmo-ficha-con-episodios');
            cargarTemporada(elegida);
        }).catch(function (e) { console.debug('Vidazmo ficha temps', e); });
    }

    /* ---- De un capítulo o temporada a su serie ---- */
    function ponerIrASerie(pagina, item) {
        var botones = pagina.querySelector('.mainDetailButtons');
        var viejo = pagina.querySelector('.vidazmo-ficha-btn-serie');
        if (viejo) viejo.remove();
        if (!botones || !item.SeriesId || !/^(Episode|Season)$/.test(item.Type)) return;
        var b = el('button', 'button-flat detailButton vidazmo-ficha-btn-serie');
        b.type = 'button';
        var cont = el('div', 'detailButton-content');
        var ico = el('span', 'material-icons detailButton-icon video_library');
        ico.setAttribute('aria-hidden', 'true');
        cont.appendChild(ico);
        cont.appendChild(el('span', 'vidazmo-ficha-btn-pistas-texto', 'Ver todos los capítulos'));
        b.appendChild(cont);
        b.addEventListener('click', function () {
            pedida = item.Type === 'Season' ? item.Id : item.SeasonId;
            abrirFicha({ Id: item.SeriesId, ServerId: item.ServerId });
        });
        botones.appendChild(b);
    }

    /* ---- «Más de la temporada»: por orden, empezando por el capítulo abierto ---- */
    function colocarTemporada(pagina, id) {
        var sec = pagina.querySelector('.moreFromSeasonSection:not(.hide)');
        var carta = sec && sec.querySelector('.card[data-id="' + id + '"]');
        if (!carta || sec.vidazmoCarta === carta) return;
        sec.vidazmoCarta = carta;
        carta.classList.add('vidazmo-ficha-actual');
        // Jellyfin mueve la fila por su cuenta al pintarla y al cargar: se coloca después, salvo que ya la estén moviendo
        var tira = sec.querySelector('.emby-scroller');
        var dentro = carta.parentNode;
        var tocada = false;
        if (!tira) return;
        ['pointerdown', 'wheel', 'keydown'].forEach(function (t) {
            tira.addEventListener(t, function () { tocada = true; }, { once: true, passive: true });
        });
        [700, 1500, 2600].forEach(function (ms) {
            setTimeout(function () {
                if (tocada || !carta.isConnected || !carta.offsetWidth) return;
                var salto = carta.getBoundingClientRect().left - dentro.querySelector('.card').getBoundingClientRect().left;
                if (Math.abs(tira.scrollLeft - salto) < 2) return;
                // En móvil, hueco al final para que también el último pueda quedar el primero
                var falta = salto - (tira.scrollWidth - tira.clientWidth);
                if (window.innerWidth < 900 && tira.scrollWidth > tira.clientWidth && falta > 0) {
                    var hueco = dentro.querySelector('.vidazmo-ficha-hueco') || dentro.appendChild(el('div', 'vidazmo-ficha-hueco'));
                    hueco.style.cssText = 'flex:none;height:1px;width:' + Math.ceil(hueco.offsetWidth + falta) + 'px';
                }
                tira.scrollTo({ left: salto, behavior: 'auto' });
            }, ms);
        });
    }

    /* ---- Etiqueta VO en pistas de audio (usando idioma original de Seerr, cero falsos positivos) ---- */
    var ISO_AUDIO = {
        en: ['eng', 'en'], es: ['spa', 'es'], ja: ['jpn', 'ja'], fr: ['fre', 'fra', 'fr'],
        de: ['ger', 'deu', 'de'], it: ['ita', 'it'], pt: ['por', 'pt'], ko: ['kor', 'ko'],
        zh: ['chi', 'zho', 'zh'], ru: ['rus', 'ru'], ar: ['ara', 'ar'], hi: ['hin', 'hi'],
        pl: ['pol', 'pl'], nl: ['dut', 'nld', 'nl'], sv: ['swe', 'sv'], da: ['dan', 'da'],
        no: ['nor', 'nob', 'nno', 'no'], fi: ['fin', 'fi'], tr: ['tur', 'tr'], ca: ['cat', 'ca'],
        eu: ['baq', 'eus', 'eu'], gl: ['glg', 'gl'], th: ['tha', 'th'], cs: ['ces', 'cze', 'cs'],
        hu: ['hun', 'hu'], el: ['gre', 'ell', 'el'], he: ['heb', 'he'], uk: ['ukr', 'uk'],
        ro: ['ron', 'rum', 'ro'], vi: ['vie', 'vi'], id: ['ind', 'id']
    };

    function aplicarVO(pagina, indicesVo) {
        if (!indicesVo || !indicesVo.length) return;
        var sel = pagina.querySelector('.trackSelections .selectAudio');
        if (!sel) return;
        var tieneVo = false;
        Array.prototype.forEach.call(sel.options, function (opt) {
            var idx = parseInt(opt.value, 10);
            if (indicesVo.indexOf(idx) >= 0) {
                tieneVo = true;
                if (!opt.dataset.vidazmoVo && !/\bVO\b/.test(opt.textContent)) {
                    opt.dataset.vidazmoVo = '1';
                    opt.textContent = opt.textContent + ' · VO';
                }
            }
        });
        if (!tieneVo) return;
        var info = pagina.querySelector('.infoWrapper');
        if (info && !info.querySelector('.vidazmo-ficha-vo')) {
            var generos = info.querySelector('.vidazmo-ficha-generos');
            var badge = el('span', 'vidazmo-ficha-vo', 'VO');
            badge.title = 'Incluye audio en versión original';
            if (generos) generos.appendChild(badge);
            else info.appendChild(badge);
        }
    }

    function ponerIdiomaOriginal(a, pagina, item) {
        delete pagina.vidazmoVoIndices;
        if (!window.vidazmoSolicitudes || !window.vidazmoSolicitudes.activo()) return;
        var fuentes = item && item.MediaSources;
        if (!fuentes || !fuentes.length) return;
        var audios = (fuentes[0].MediaStreams || []).filter(function (s) { return s.Type === 'Audio'; });
        if (!audios.length) return;
        a.getJSON(a.getUrl('Vidazmo/Solicitudes/IdiomaOriginal', { itemId: item.Id })).then(function (r) {
            if (!pagina.isConnected || pagina.dataset.vidazmoId !== item.Id) return;
            var iso = r && r.idioma ? String(r.idioma).toLowerCase().trim() : '';
            var codigos = ISO_AUDIO[iso];
            if (!codigos) return;
            var indices = audios.filter(function (s) {
                var lang = (s.Language || '').toLowerCase().trim();
                return lang && codigos.indexOf(lang) >= 0;
            }).map(function (s) { return s.Index; });
            if (!indices.length) return;
            pagina.vidazmoVoIndices = indices;
            aplicarVO(pagina, indices);
        }).catch(function () { /* sin VO si falla */ });
    }

    /* ---- Arranque en #/details ---- */
    function cargarFicha(a, pagina, id) {
        pagina.dataset.vidazmoId = id;
        pagina.classList.add('vidazmo-ficha');

        a.getItem(a.getCurrentUserId(), id).then(function (item) {
            if (!pagina.isConnected || pagina.dataset.vidazmoId !== id) return;
            ponerFondoYLogo(a, pagina, item);
            ponerGeneros(pagina, item);
            ponerSeVa(pagina, item);
            prepararSinopsis(pagina);
            prepararPistas(pagina);
            ponerIdiomaOriginal(a, pagina, item);
            ponerDescargar(a, pagina, item);
            ponerCorazon(pagina);
            ponerTrailer(pagina);
            ponerIrASerie(pagina, item);
            if (item.Type !== 'Series') pedida = null;

            if (item.Type === 'Series') {
                a.getNextUpEpisodes({ SeriesId: item.Id, UserId: a.getCurrentUserId(), Limit: 1 })
                    .then(function (r) { return r && r.Items && r.Items[0] || null; })
                    .catch(function () { return null; })
                    .then(function (ep) {
                        if (!pagina.isConnected || pagina.dataset.vidazmoId !== id) return;
                        ponerTextoPlay(a, pagina, item, ep);
                        montarEpisodios(a, pagina, item, ep);
                    });
            } else {
                ponerTextoPlay(a, pagina, item, null);
                montarEpisodios(a, pagina, item, null);
            }
        }).catch(function (e) { console.debug('Vidazmo ficha', e); });
    }

    function montar() {
        if (/^#\/video/.test(location.hash)) {
            viendo = true;
            return;
        }
        if (!/^#\/details/.test(location.hash)) {
            if (hojaActiva) cerrarPistas();
            return;
        }
        var a = window.ApiClient;
        var id = idActual();
        var pagina = paginaActiva();
        if (!a || !a.getCurrentUserId() || !id || !pagina || raiz.classList.contains('layout-tv')) return;

        // Al volver de un vídeo, el botón y el progreso de los capítulos han cambiado
        if (viendo) {
            viendo = false;
            delete pagina.dataset.vidazmoId;
        }

        // Jellyfin rellena trackSelections y overview de forma asíncrona: re-enganchamos si cambian
        if (pagina.dataset.vidazmoId === id) {
            prepararPistas(pagina);
            if (pagina.vidazmoVoIndices) aplicarVO(pagina, pagina.vidazmoVoIndices);
            ponerTrailer(pagina);
            colocarTemporada(pagina, id);
            if (!pagina.querySelector('.vidazmo-ficha-sinopsis-mas')) {
                var ov = pagina.querySelector('.detailSectionContent .overview');
                if (ov && !ov.classList.contains('vidazmo-ficha-sinopsis-plegada') && ov.textContent && ov.textContent.trim().length >= 130) {
                    prepararSinopsis(pagina);
                }
            }
            return;
        }
        cargarFicha(a, pagina, id);
    }

    /* Algo ha cambiado: botón y capítulos otra vez, en la misma temporada */
    window.vidazmoFicha = {
        corazon: verCorazon, // para ajustes.js
        esconderCorazon: esconderCorazon,
        alDia: function () {
            var pagina = /^#\/details/.test(location.hash) && paginaActiva();
            if (!pagina || !pagina.dataset.vidazmoId || hojaActiva) return;
            var sec = pagina.querySelector('.vidazmo-ficha-episodios');
            if (sec) pedida = sec.vidazmoTemporada;
            delete pagina.dataset.vidazmoId;
            pronto();
        }
    };

    var pendiente = false;
    function pronto() {
        if (pendiente) return;
        pendiente = true;
        requestAnimationFrame(function () {
            pendiente = false;
            try { montar(); } catch (e) { console.debug('Vidazmo ficha', e); }
        });
    }

    document.addEventListener('keydown', function (e) {
        if (e.key === 'Escape' && hojaActiva && !hojaActiva.conCapas) cerrarPistas();
    });
    window.addEventListener('hashchange', pronto);
    document.addEventListener('DOMContentLoaded', function () {
        pronto();
        new MutationObserver(pronto).observe(document.body, { childList: true, subtree: true });
    });
})();
