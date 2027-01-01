/* Solicitudes propias (Seerr): buscar, pedir, aprobar/rechazar y ver estado/descargas sin Jellyfin Enhanced. */
(function () {
    'use strict';
    var estado = { id: '', activo: false, esAdmin: false, pendientes: 0, consultando: false };

    function api() { return window.ApiClient; }

    function el(tipo, clase, texto) {
        var e = document.createElement(tipo);
        if (clase) e.className = clase;
        if (texto !== undefined && texto !== null && texto !== '') e.textContent = texto;
        return e;
    }

    function icono(nombre) {
        var i = el('span', 'material-icons ' + nombre);
        i.setAttribute('aria-hidden', 'true');
        return i;
    }

    function boton(clase, texto, accion) {
        var b = el('button', clase, texto);
        b.type = 'button';
        if (accion) b.addEventListener('click', accion);
        return b;
    }

    function traer(ruta, datos) { return api().getJSON(api().getUrl(ruta, datos)); }

    function mandar(ruta, cuerpo) {
        return api().ajax({
            type: 'POST',
            url: api().getUrl(ruta),
            data: cuerpo ? JSON.stringify(cuerpo) : undefined,
            contentType: cuerpo ? 'application/json' : undefined,
            dataType: 'json'
        });
    }

    function errorTexto(e, defecto) {
        if (e && typeof e.json === 'function') {
            return e.json().then(function (r) { return (r && r.error) || defecto; }).catch(function () { return defecto; });
        }
        return Promise.resolve((e && e.responseJSON && e.responseJSON.error) || defecto);
    }

    function gigas(n) {
        if (n == null) return '';
        var g = n / 1073741824;
        return ' (' + (g >= 1024 ? (g / 1024).toFixed(1).replace('.', ',') + ' TB' : Math.round(g) + ' GB') + ' libres)';
    }

    function fechaCorta(iso) {
        if (!iso) return '';
        var d = new Date(iso);
        if (isNaN(d.getTime())) return '';
        return d.toLocaleDateString('es', { day: 'numeric', month: 'short' });
    }

    function etiquetaEstado(item) {
        if (item.estado === 1) return ['Pendiente', 'pendiente'];
        if (item.estado === 3) return ['Rechazada', 'rechazada'];
        if (item.estadoMedia === 5) return ['Disponible', 'disponible'];
        if (item.estadoMedia === 4) return ['Parcial', 'aprobada'];
        if (item.progreso != null) return ['Descargando', 'aprobada'];
        if (item.estado === 2) return ['Aprobada', 'aprobada'];
        return ['En curso', 'aprobada'];
    }

    /* ---- Consultar si Solicitudes propias está activo ---- */
    function refrescarEstado() {
        var a = api();
        var uid = a && a.accessToken() && a.getCurrentUserId();
        if (!uid) {
            estado = { id: '', activo: false, esAdmin: false, pendientes: 0, consultando: false };
            return Promise.resolve(estado);
        }
        if (estado.consultando) return Promise.resolve(estado);
        estado.consultando = true;
        return traer('Vidazmo/Solicitudes/Estado').then(function (r) {
            estado = {
                id: uid,
                activo: !!(r && r.activo),
                esAdmin: !!(r && r.esAdmin),
                pendientes: (r && r.pendientes) || 0,
                consultando: false
            };
            comprobarPendienteApp();
            return estado;
        }).catch(function () {
            estado.consultando = false;
            return estado;
        });
    }

    /* ---- Modal de opciones para Pedir o Aprobar ---- */
    function modalOpciones(modo, datos, alTerminar) {
        var esAprobar = modo === 'aprobar';
        var tituloModal = (esAprobar ? 'Aprobar: ' : 'Pedir: ') + datos.titulo;
        var fondo = window.vidazmoCapas.abrir('vidazmo-hoja vidazmo-sol-modal', tituloModal);
        fondo.addEventListener('click', function (e) { if (e.target === fondo) window.vidazmoCapas.cerrar(); });
        var caja = el('div', 'vidazmo-hoja-caja');
        caja.appendChild(el('h2', '', tituloModal));
        if (esAprobar && datos.solicitante) {
            caja.appendChild(el('p', 'vidazmo-hoja-texto', 'Pedido por ' + datos.solicitante + (datos.tipo === 'tv' ? ' · Serie' : ' · Película')));
        }
        var cuerpo = el('div');
        cuerpo.appendChild(el('p', 'vidazmo-hoja-texto', 'Cargando opciones…'));
        caja.appendChild(cuerpo);
        fondo.appendChild(caja);

        traer('Vidazmo/Solicitudes/Opciones', { tipo: datos.tipo, mediaId: datos.mediaId }).then(function (op) {
            if (!caja.isConnected) return;
            cuerpo.textContent = '';

            var servidores = op.servidores || [];
            var selServidor = null;
            var selPerfil = null;
            var selCarpeta = null;
            var servidorActual = servidores.find(function (s) {
                return datos.serverId != null ? s.id === datos.serverId : (s.porDefecto && !!s.is4k === !!datos.is4k);
            }) || servidores.find(function (s) { return s.porDefecto; }) || servidores[0] || null;

            if (servidores.length > 1) {
                var lServ = el('label', 'vidazmo-sol-campo', 'Servidor / Calidad base');
                selServidor = el('select');
                servidores.forEach(function (s) {
                    var o = el('option', '', s.nombre + (s.is4k ? ' (4K)' : ''));
                    o.value = String(s.id);
                    if (servidorActual && s.id === servidorActual.id) o.selected = true;
                    selServidor.appendChild(o);
                });
                lServ.appendChild(selServidor);
                cuerpo.appendChild(lServ);
            }

            var lPerf = el('label', 'vidazmo-sol-campo', 'Perfil de calidad');
            selPerfil = el('select');
            lPerf.appendChild(selPerfil);
            cuerpo.appendChild(lPerf);

            var lCarp = null;
            if (esAprobar || estado.esAdmin) {
                lCarp = el('label', 'vidazmo-sol-campo', 'Disco / carpeta destino');
                selCarpeta = el('select');
                lCarp.appendChild(selCarpeta);
                cuerpo.appendChild(lCarp);
            }

            function rellenarServidor(s) {
                servidorActual = s;
                selPerfil.textContent = '';
                var perfiles = (s && s.perfiles) || [];
                perfiles.forEach(function (p) {
                    var o = el('option', '', p.nombre);
                    o.value = String(p.id);
                    var elegido = datos.profileId != null ? datos.profileId : s.perfilDefecto;
                    if (elegido != null && p.id === elegido) o.selected = true;
                    selPerfil.appendChild(o);
                });
                lPerf.hidden = !perfiles.length;

                if (selCarpeta && lCarp) {
                    selCarpeta.textContent = '';
                    var carpetas = (s && s.carpetas) || [];
                    carpetas.forEach(function (c) {
                        var o = el('option', '', c.ruta + gigas(c.libre));
                        o.value = c.ruta;
                        var elegida = datos.rootFolder || s.carpetaDefecto;
                        if (elegida && c.ruta === elegida) o.selected = true;
                        selCarpeta.appendChild(o);
                    });
                    lCarp.hidden = !carpetas.length;
                }
            }

            rellenarServidor(servidorActual);
            if (selServidor) {
                selServidor.addEventListener('change', function () {
                    var sid = parseInt(selServidor.value, 10);
                    var encontrado = servidores.find(function (s) { return s.id === sid; });
                    if (encontrado) rellenarServidor(encontrado);
                });
            }

            var tempsMarcadas = {};
            var listaTemps = (datos.tipo === 'tv' && op.temporadas) ? op.temporadas : [];
            if (listaTemps.length) {
                var inicial = (datos.temporadas && datos.temporadas.length) ? datos.temporadas : listaTemps.map(function (t) { return t.numero; });
                inicial.forEach(function (n) { tempsMarcadas[n] = true; });

                var rotuloT = el('div', 'vidazmo-sol-campo', 'Temporadas');
                cuerpo.appendChild(rotuloT);
                var contT = el('div', 'vidazmo-sol-temps');
                var botonesT = [];

                var btnTodas = boton('vidazmo-sol-temp', 'Todas', function () {
                    var todasYa = listaTemps.every(function (t) { return !!tempsMarcadas[t.numero]; });
                    listaTemps.forEach(function (t) { tempsMarcadas[t.numero] = !todasYa; });
                    pintarTemps();
                });
                contT.appendChild(btnTodas);

                listaTemps.forEach(function (t) {
                    var bt = boton('vidazmo-sol-temp', 'T' + t.numero + (t.episodios ? ' (' + t.episodios + ')' : ''), function () {
                        tempsMarcadas[t.numero] = !tempsMarcadas[t.numero];
                        pintarTemps();
                    });
                    bt.dataset.num = String(t.numero);
                    contT.appendChild(bt);
                    botonesT.push(bt);
                });

                function pintarTemps() {
                    var todas = listaTemps.every(function (t) { return !!tempsMarcadas[t.numero]; });
                    btnTodas.classList.toggle('marcada', todas);
                    botonesT.forEach(function (bt) {
                        bt.classList.toggle('marcada', !!tempsMarcadas[parseInt(bt.dataset.num, 10)]);
                    });
                }
                pintarTemps();
                cuerpo.appendChild(contT);
            }

            var mal = el('p', 'vidazmo-hoja-texto vidazmo-ajustes-mal');
            mal.setAttribute('role', 'alert');
            cuerpo.appendChild(mal);

            var pie = el('div', 'vidazmo-sol-modal-acciones');
            var cancelarBtn = boton('vidazmo-sol-btn', 'Cancelar', function () { window.vidazmoCapas.cerrar(); });
            pie.appendChild(cancelarBtn);

            if (esAprobar) {
                var rechazarBtn = boton('vidazmo-sol-btn rechazar', 'Rechazar', function () {
                    rechazarBtn.disabled = true;
                    aprobarBtn.disabled = true;
                    mal.textContent = '';
                    mandar('Vidazmo/Solicitudes/' + datos.id + '/Rechazar').then(function () {
                        window.vidazmoCapas.cerrar(function () { alTerminar('Solicitud rechazada.'); });
                    }).catch(function (e) {
                        rechazarBtn.disabled = false;
                        aprobarBtn.disabled = false;
                        errorTexto(e, 'No se ha podido rechazar.').then(function (m) { mal.textContent = m; });
                    });
                });
                pie.appendChild(rechazarBtn);
            }

            var aprobarBtn = boton('vidazmo-sol-btn ' + (esAprobar ? 'aprobar' : 'primario'), esAprobar ? 'Aprobar' : 'Enviar solicitud', function () {
                var seasons = listaTemps.length
                    ? listaTemps.filter(function (t) { return !!tempsMarcadas[t.numero]; }).map(function (t) { return t.numero; })
                    : null;
                if (listaTemps.length && !seasons.length) {
                    mal.textContent = 'Elige al menos una temporada.';
                    return;
                }
                aprobarBtn.disabled = true;
                mal.textContent = '';
                var payload = {
                    tipo: datos.tipo,
                    mediaId: datos.mediaId,
                    is4k: !!(servidorActual && servidorActual.is4k),
                    serverId: servidorActual ? servidorActual.id : null,
                    profileId: selPerfil && selPerfil.value ? parseInt(selPerfil.value, 10) : null,
                    rootFolder: selCarpeta && selCarpeta.value ? selCarpeta.value : null,
                    seasons: seasons
                };
                var ruta = esAprobar ? ('Vidazmo/Solicitudes/' + datos.id + '/Aprobar') : 'Vidazmo/Solicitudes/Pedir';
                mandar(ruta, payload).then(function () {
                    window.vidazmoCapas.cerrar(function () {
                        alTerminar(esAprobar ? 'Solicitud aprobada.' : 'Solicitud enviada.');
                    });
                }).catch(function (e) {
                    aprobarBtn.disabled = false;
                    errorTexto(e, esAprobar ? 'No se ha podido aprobar.' : 'No se ha podido crear la solicitud.').then(function (m) { mal.textContent = m; });
                });
            });
            pie.appendChild(aprobarBtn);
            cuerpo.appendChild(pie);
        }).catch(function (e) {
            if (!caja.isConnected) return;
            cuerpo.textContent = '';
            errorTexto(e, 'No se han podido cargar las opciones de Seerr.').then(function (m) {
                cuerpo.appendChild(el('p', 'vidazmo-hoja-texto vidazmo-ajustes-mal', m));
                var pie = el('div', 'vidazmo-sol-modal-acciones');
                pie.appendChild(boton('vidazmo-sol-btn', 'Cerrar', function () { window.vidazmoCapas.cerrar(); }));
                cuerpo.appendChild(pie);
            });
        });
    }

    /* ---- Pantalla principal de Solicitudes ---- */
    function abrir(focoId) {
        if (!window.vidazmoCapas) return;
        // Si ya está abierta, cerramos y reabrimos para refrescar y enfocar
        var existente = document.querySelector('.vidazmo-sol');
        if (existente) {
            window.vidazmoCapas.cerrar(function () { abrir(focoId); });
            return;
        }

        var capa = window.vidazmoCapas.abrir('vidazmo-sol', 'Solicitudes');
        var cab = el('div', 'vidazmo-sol-cab');
        var atras = boton('vidazmo-papelera-atras', '', function () { window.vidazmoCapas.cerrar(); });
        atras.setAttribute('aria-label', 'Volver');
        atras.appendChild(icono('arrow_back'));
        cab.appendChild(atras);
        cab.appendChild(el('h2', '', 'Solicitudes'));
        var btnRefrescar = boton('vidazmo-sol-refrescar', '', function () { cargarLista(); });
        btnRefrescar.setAttribute('aria-label', 'Actualizar');
        btnRefrescar.appendChild(icono('refresh'));
        cab.appendChild(btnRefrescar);
        capa.appendChild(cab);

        var aviso = el('div', 'vidazmo-papelera-aviso');
        aviso.setAttribute('role', 'status');
        capa.appendChild(aviso);
        function avisar(texto, malo) {
            aviso.textContent = texto || '';
            aviso.classList.toggle('vidazmo-papelera-error', !!malo);
        }

        var tabs = el('div', 'vidazmo-sol-tabs');
        var tabPendientes = boton('vidazmo-sol-tab activa', 'Pendientes', function () { cambiarTab('pendientes'); });
        var chapaPend = el('span', 'vidazmo-sol-chapa', '0');
        tabPendientes.appendChild(chapaPend);
        var tabPedir = boton('vidazmo-sol-tab', 'Pedir', function () { cambiarTab('pedir'); });
        var tabTodas = boton('vidazmo-sol-tab', 'Todas / Descargas', function () { cambiarTab('todas'); });
        tabs.appendChild(tabPendientes);
        tabs.appendChild(tabPedir);
        tabs.appendChild(tabTodas);
        capa.appendChild(tabs);

        var cuerpo = el('div');
        capa.appendChild(cuerpo);
        atras.focus({ preventScroll: true });

        var tabActual = 'pendientes';
        var filtroPend = 'usuarios'; // usuarios | recomendaciones | todas
        var filtroTodas = 'todas'; // todas | descargando | aprobadas | disponibles | rechazadas
        var datosLista = { esAdmin: estado.esAdmin, pendientesTotal: 0, pendientesUsuarios: 0, pendientesRecomendaciones: 0, solicitudes: [] };
        var ultimaBusqueda = '';
        var resultadosBusqueda = null;
        var focoPendiente = focoId ? parseInt(focoId, 10) : 0;

        function cambiarTab(t) {
            tabActual = t;
            tabPendientes.classList.toggle('activa', t === 'pendientes');
            tabPedir.classList.toggle('activa', t === 'pedir');
            tabTodas.classList.toggle('activa', t === 'todas');
            pintarCuerpo();
        }

        function crearTarjeta(item, modoPendiente) {
            var card = el('article', 'vidazmo-sol-card' + (focoPendiente && item.id === focoPendiente ? ' destacada' : ''));
            card.dataset.solId = String(item.id);
            var top = el('div', 'vidazmo-sol-card-top');
            var poster = el('div', 'vidazmo-sol-poster');
            if (item.poster) {
                var img = el('img');
                img.src = item.poster;
                img.alt = item.titulo;
                img.loading = 'lazy';
                poster.appendChild(img);
            } else {
                poster.appendChild(icono(item.tipo === 'tv' ? 'tv' : 'movie'));
            }
            top.appendChild(poster);

            var info = el('div', 'vidazmo-sol-info');
            info.appendChild(el('h3', 'vidazmo-sol-titulo', item.titulo + (item.anio ? ' (' + item.anio + ')' : '')));
            var meta = el('div', 'vidazmo-sol-meta');
            var est = etiquetaEstado(item);
            meta.appendChild(el('span', 'vidazmo-sol-etiqueta ' + est[1], est[0]));
            meta.appendChild(el('span', '', item.tipo === 'tv' ? 'Serie' : 'Película'));
            if (item.is4k) meta.appendChild(el('span', 'vidazmo-sol-etiqueta k4', '4K'));
            if (item.esRecomendacion) meta.appendChild(el('span', 'vidazmo-sol-etiqueta rec', 'Recomendación'));
            info.appendChild(meta);

            var lineaQuien = 'Por ' + item.solicitante + (item.creadaEn ? ' · ' + fechaCorta(item.creadaEn) : '');
            if (item.temporadas && item.temporadas.length) {
                lineaQuien += ' · T' + item.temporadas.join(', T');
            }
            info.appendChild(el('div', 'vidazmo-sol-meta', lineaQuien));
            top.appendChild(info);
            card.appendChild(top);

            if (item.progreso != null) {
                var prog = el('div', 'vidazmo-sol-progreso');
                var barra = el('div', 'vidazmo-sol-progreso-barra');
                var relleno = el('div', 'vidazmo-sol-progreso-relleno');
                relleno.style.width = item.progreso + '%';
                barra.appendChild(relleno);
                prog.appendChild(barra);
                prog.appendChild(el('div', 'vidazmo-sol-progreso-txt', 'Descargando ' + item.progreso + '%' + (item.tiempoRestante ? ' · queda ' + item.tiempoRestante : '')));
                card.appendChild(prog);
            }

            if (modoPendiente && datosLista.esAdmin && item.estado === 1) {
                var acc = el('div', 'vidazmo-sol-acciones');
                acc.appendChild(boton('vidazmo-sol-btn aprobar', 'Aprobar', function () {
                    modalOpciones('aprobar', item, function (msg) {
                        avisar(msg);
                        cargarLista();
                    });
                }));
                acc.appendChild(boton('vidazmo-sol-btn rechazar', 'Rechazar', function () {
                    var confirmar = window.vidazmoAdministrar && window.vidazmoAdministrar.confirmar
                        ? window.vidazmoAdministrar.confirmar('¿Rechazar «' + item.titulo + '»?', 'La solicitud se marcará como rechazada en Seerr.', 'Rechazar', true)
                        : Promise.resolve(true);
                    confirmar.then(function () {
                        return mandar('Vidazmo/Solicitudes/' + item.id + '/Rechazar');
                    }).then(function () {
                        avisar('Solicitud rechazada.');
                        cargarLista();
                    }).catch(function (e) {
                        if (e !== 'cancelado') errorTexto(e, 'No se ha podido rechazar.').then(function (m) { avisar(m, true); });
                    });
                }));
                card.appendChild(acc);
            }

            return card;
        }

        function pintarPendientes() {
            var filtros = el('div', 'vidazmo-sol-filtros');
            [
                ['usuarios', 'Usuarios (' + datosLista.pendientesUsuarios + ')'],
                ['recomendaciones', 'Recomendaciones (' + datosLista.pendientesRecomendaciones + ')'],
                ['todas', 'Todas (' + datosLista.pendientesTotal + ')']
            ].forEach(function (f) {
                var b = boton('vidazmo-sol-chip' + (filtroPend === f[0] ? ' activo' : ''), f[1], function () {
                    filtroPend = f[0];
                    pintarCuerpo();
                });
                filtros.appendChild(b);
            });
            cuerpo.appendChild(filtros);

            var filtradas = datosLista.solicitudes.filter(function (x) {
                if (x.estado !== 1) return false;
                if (filtroPend === 'usuarios') return !x.esRecomendacion;
                if (filtroPend === 'recomendaciones') return x.esRecomendacion;
                return true;
            });

            if (!filtradas.length) {
                var vacio = el('div', 'vidazmo-sol-vacio');
                vacio.appendChild(icono('check_circle_outline'));
                vacio.appendChild(el('strong', '', 'No hay solicitudes pendientes aquí'));
                vacio.appendChild(el('span', '', filtroPend === 'usuarios' && datosLista.pendientesRecomendaciones > 0
                    ? 'Hay ' + datosLista.pendientesRecomendaciones + ' en Recomendaciones.'
                    : 'Todo al día.'));
                cuerpo.appendChild(vacio);
                return;
            }

            var grid = el('div', 'vidazmo-sol-lista');
            filtradas.forEach(function (item) { grid.appendChild(crearTarjeta(item, true)); });
            cuerpo.appendChild(grid);
        }

        function pintarPedir() {
            var form = el('form', 'vidazmo-sol-busqueda');
            var caja = el('div', 'vidazmo-sol-busqueda-caja');
            caja.appendChild(icono('search'));
            var input = el('input');
            input.type = 'search';
            input.placeholder = 'Buscar película o serie…';
            input.setAttribute('aria-label', 'Buscar película o serie');
            input.value = ultimaBusqueda;
            caja.appendChild(input);
            form.appendChild(caja);
            var btn = el('button', 'vidazmo-sol-buscar-btn', 'Buscar');
            btn.type = 'submit';
            form.appendChild(btn);
            cuerpo.appendChild(form);

            var zonaRes = el('div');
            cuerpo.appendChild(zonaRes);

            function pintarResultados(lista) {
                zonaRes.textContent = '';
                if (lista === null) {
                    var vacio = el('div', 'vidazmo-sol-vacio');
                    vacio.appendChild(icono('movie_filter'));
                    vacio.appendChild(el('strong', '', 'Busca lo que quieras pedir'));
                    vacio.appendChild(el('span', '', 'Podrás elegir el perfil de calidad y, en series, qué temporadas.'));
                    zonaRes.appendChild(vacio);
                    return;
                }
                if (!lista.length) {
                    var sin = el('div', 'vidazmo-sol-vacio');
                    sin.appendChild(icono('search_off'));
                    sin.appendChild(el('strong', '', 'Sin resultados'));
                    sin.appendChild(el('span', '', 'Prueba con otro título.'));
                    zonaRes.appendChild(sin);
                    return;
                }
                var grid = el('div', 'vidazmo-sol-lista');
                lista.forEach(function (r) {
                    var card = el('article', 'vidazmo-sol-card');
                    var top = el('div', 'vidazmo-sol-card-top');
                    var poster = el('div', 'vidazmo-sol-poster');
                    if (r.poster) {
                        var img = el('img');
                        img.src = r.poster;
                        img.alt = r.titulo;
                        img.loading = 'lazy';
                        poster.appendChild(img);
                    } else {
                        poster.appendChild(icono(r.tipo === 'tv' ? 'tv' : 'movie'));
                    }
                    top.appendChild(poster);

                    var info = el('div', 'vidazmo-sol-info');
                    info.appendChild(el('h3', 'vidazmo-sol-titulo', r.titulo + (r.anio ? ' (' + r.anio + ')' : '')));
                    var meta = el('div', 'vidazmo-sol-meta');
                    meta.appendChild(el('span', '', r.tipo === 'person' ? 'Persona' : r.tipo === 'tv' ? 'Serie' : 'Película'));
                    if (r.tipo !== 'person') {
                        if (r.estadoMedia === 5) meta.appendChild(el('span', 'vidazmo-sol-etiqueta disponible', 'Ya disponible'));
                        else if (r.estadoMedia === 3 || r.estadoMedia === 4) meta.appendChild(el('span', 'vidazmo-sol-etiqueta aprobada', 'En curso'));
                        else if (r.estadoMedia === 2) meta.appendChild(el('span', 'vidazmo-sol-etiqueta pendiente', 'Ya pedida'));
                    }
                    info.appendChild(meta);
                    if (r.sinopsis) info.appendChild(el('p', 'vidazmo-sol-sinopsis', r.sinopsis));
                    top.appendChild(info);
                    card.appendChild(top);

                    var acc = el('div', 'vidazmo-sol-acciones');
                    if (r.tipo === 'person') {
                        acc.appendChild(boton('vidazmo-sol-btn primario', 'Ver filmografía', function () {
                            abrirPersona(r.id, r.titulo);
                        }));
                    } else {
                        var puedePedir = r.estadoMedia !== 5 || r.tipo === 'tv';
                        var bPedir = boton('vidazmo-sol-btn primario', r.estadoMedia === 5 ? 'Pedir otra temporada' : 'Pedir', function () {
                            modalOpciones('pedir', { mediaId: r.id, tipo: r.tipo, titulo: r.titulo }, function (msg) {
                                avisar(msg);
                                cargarLista();
                            });
                        });
                        bPedir.disabled = !puedePedir;
                        acc.appendChild(bPedir);
                    }
                    card.appendChild(acc);
                    grid.appendChild(card);
                });
                zonaRes.appendChild(grid);
            }

            form.addEventListener('submit', function (e) {
                e.preventDefault();
                var q = input.value.trim();
                if (!q) return;
                ultimaBusqueda = q;
                avisar('');
                zonaRes.textContent = '';
                zonaRes.appendChild(el('p', 'vidazmo-papelera-texto', 'Buscando…'));
                traer('Vidazmo/Solicitudes/Buscar', { q: q }).then(function (res) {
                    if (!capa.isConnected) return;
                    resultadosBusqueda = (res && res.resultados) || [];
                    pintarResultados(resultadosBusqueda);
                }).catch(function (err) {
                    errorTexto(err, 'No se ha podido buscar en Seerr.').then(function (m) { avisar(m, true); });
                    zonaRes.textContent = '';
                });
            });

            pintarResultados(resultadosBusqueda);
        }

        function pintarTodas() {
            var filtros = el('div', 'vidazmo-sol-filtros');
            [
                ['todas', 'Todas'],
                ['descargando', 'Descargando'],
                ['aprobadas', 'Aprobadas'],
                ['disponibles', 'Disponibles'],
                ['rechazadas', 'Rechazadas']
            ].forEach(function (f) {
                filtros.appendChild(boton('vidazmo-sol-chip' + (filtroTodas === f[0] ? ' activo' : ''), f[1], function () {
                    filtroTodas = f[0];
                    pintarCuerpo();
                }));
            });
            cuerpo.appendChild(filtros);

            var filtradas = datosLista.solicitudes.filter(function (x) {
                if (filtroTodas === 'descargando') return x.progreso != null || (x.estado === 2 && x.estadoMedia === 3);
                if (filtroTodas === 'aprobadas') return x.estado === 2 && x.estadoMedia !== 5;
                if (filtroTodas === 'disponibles') return x.estadoMedia === 5;
                if (filtroTodas === 'rechazadas') return x.estado === 3;
                return true;
            });

            if (!filtradas.length) {
                var vacio = el('div', 'vidazmo-sol-vacio');
                vacio.appendChild(icono('inbox'));
                vacio.appendChild(el('strong', '', 'No hay solicitudes en este filtro'));
                cuerpo.appendChild(vacio);
                return;
            }

            var grid = el('div', 'vidazmo-sol-lista');
            filtradas.forEach(function (item) { grid.appendChild(crearTarjeta(item, false)); });
            cuerpo.appendChild(grid);
        }

        function pintarCuerpo() {
            chapaPend.textContent = String(datosLista.pendientesTotal || 0);
            cuerpo.textContent = '';
            if (tabActual === 'pendientes') pintarPendientes();
            else if (tabActual === 'pedir') pintarPedir();
            else pintarTodas();
        }

        function cargarLista() {
            cuerpo.textContent = '';
            cuerpo.appendChild(el('p', 'vidazmo-papelera-texto', 'Cargando solicitudes…'));
            traer('Vidazmo/Solicitudes/Lista', { filtro: 'all', limite: 100 }).then(function (r) {
                if (!capa.isConnected) return;
                datosLista = r || datosLista;
                estado.esAdmin = !!datosLista.esAdmin;
                estado.pendientes = datosLista.pendientesTotal || 0;

                // Si venimos de una notificación Android con un ID concreto, cambiamos al filtro correcto y abrimos el modal de aprobar si está pendiente
                if (focoPendiente) {
                    var objetivo = datosLista.solicitudes.find(function (x) { return x.id === focoPendiente; });
                    if (objetivo) {
                        if (objetivo.estado === 1) {
                            tabActual = 'pendientes';
                            filtroPend = objetivo.esRecomendacion ? 'recomendaciones' : 'usuarios';
                        } else {
                            tabActual = 'todas';
                            filtroTodas = 'todas';
                        }
                        pintarCuerpo();
                        if (objetivo.estado === 1 && datosLista.esAdmin) {
                            var idAbierto = focoPendiente;
                            focoPendiente = 0;
                            setTimeout(function () {
                                if (capa.isConnected) {
                                    modalOpciones('aprobar', objetivo, function (msg) {
                                        avisar(msg);
                                        cargarLista();
                                    });
                                }
                            }, 80);
                            return;
                        }
                    }
                    focoPendiente = 0;
                }

                // Si no hay pendientes de usuarios pero sí de recomendaciones, se muestra igual el contador claro
                pintarCuerpo();
            }).catch(function (e) {
                if (!capa.isConnected) return;
                cuerpo.textContent = '';
                errorTexto(e, 'No se han podido cargar las solicitudes.').then(function (m) { avisar(m, true); });
            });
        }

        cargarLista();
    }

    function comprobarPendienteApp() {
        try {
            if (!estado.activo || !window.VidazmoApp || typeof window.VidazmoApp.solicitudPendiente !== 'function') return;
            var id = window.VidazmoApp.solicitudPendiente();
            if (id && id > 0) abrir(id);
        } catch (e) { console.debug('Vidazmo', e); }
    }

    // Refrescar al instante al cargar y al cambiar de usuario
    function vigilar() {
        var a = api();
        var uid = a && a.accessToken() && a.getCurrentUserId();
        if (uid && uid !== estado.id) refrescarEstado();
        else if (uid && estado.activo) comprobarPendienteApp();
    }
    vigilar();
    setInterval(vigilar, 1200);

    /* ---- Vista de Persona / Actor y su filmografía ---- */
    function abrirPersona(personId, nombreInicial) {
        if (!window.vidazmoCapas || !personId) return;
        var capa = window.vidazmoCapas.abrir('vidazmo-sol vidazmo-sol-persona', nombreInicial || 'Filmografía');
        var cab = el('div', 'vidazmo-sol-cab');
        var atras = boton('vidazmo-papelera-atras', '', function () { window.vidazmoCapas.cerrar(); });
        atras.setAttribute('aria-label', 'Volver');
        atras.appendChild(icono('arrow_back'));
        cab.appendChild(atras);
        var h2 = el('h2', '', nombreInicial || 'Filmografía');
        cab.appendChild(h2);
        capa.appendChild(cab);

        var aviso = el('div', 'vidazmo-papelera-aviso');
        aviso.setAttribute('role', 'status');
        capa.appendChild(aviso);
        function avisar(texto, malo) {
            aviso.textContent = texto || '';
            aviso.classList.toggle('vidazmo-papelera-error', !!malo);
        }

        var cuerpo = el('div');
        cuerpo.appendChild(el('p', 'vidazmo-papelera-texto', 'Cargando filmografía…'));
        capa.appendChild(cuerpo);
        atras.focus({ preventScroll: true });

        traer('Vidazmo/Solicitudes/Persona/' + personId).then(function (p) {
            if (!capa.isConnected) return;
            h2.textContent = (p && p.nombre) || nombreInicial || 'Filmografía';
            cuerpo.textContent = '';

            var perfil = el('div', 'vidazmo-persona-cab');
            var foto = el('div', 'vidazmo-persona-foto');
            if (p.foto) {
                var img = el('img');
                img.src = p.foto;
                img.alt = p.nombre || '';
                foto.appendChild(img);
            } else {
                foto.appendChild(icono('person'));
            }
            perfil.appendChild(foto);

            var datosP = el('div', 'vidazmo-persona-datos');
            datosP.appendChild(el('h3', '', p.nombre || ''));
            var sub = [p.departamento, p.nacimiento, p.lugar].filter(Boolean).join(' · ');
            if (sub) datosP.appendChild(el('div', 'vidazmo-sol-meta', sub));
            if (p.biografia) {
                var bio = el('p', 'vidazmo-sol-sinopsis', p.biografia);
                datosP.appendChild(bio);
            }
            perfil.appendChild(datosP);
            cuerpo.appendChild(perfil);

            var creditos = (p && p.creditos) || [];
            var filtro = 'todo';
            var filtros = el('div', 'vidazmo-sol-filtros');
            var zona = el('div');
            cuerpo.appendChild(filtros);
            cuerpo.appendChild(zona);

            function pintarCreditos() {
                filtros.textContent = '';
                var nPelis = creditos.filter(function (c) { return c.tipo === 'movie'; }).length;
                var nSeries = creditos.filter(function (c) { return c.tipo === 'tv'; }).length;
                [
                    ['todo', 'Todo (' + creditos.length + ')'],
                    ['movie', 'Películas (' + nPelis + ')'],
                    ['tv', 'Series (' + nSeries + ')']
                ].forEach(function (f) {
                    filtros.appendChild(boton('vidazmo-sol-chip' + (filtro === f[0] ? ' activo' : ''), f[1], function () {
                        filtro = f[0];
                        pintarCreditos();
                    }));
                });

                zona.textContent = '';
                var lista = creditos.filter(function (c) { return filtro === 'todo' || c.tipo === filtro; });
                if (!lista.length) {
                    var vacio = el('div', 'vidazmo-sol-vacio');
                    vacio.appendChild(icono('movie_filter'));
                    vacio.appendChild(el('strong', '', 'Sin títulos en este filtro'));
                    zona.appendChild(vacio);
                    return;
                }

                var grid = el('div', 'vidazmo-sol-lista');
                lista.forEach(function (c) {
                    var card = el('article', 'vidazmo-sol-card');
                    var top = el('div', 'vidazmo-sol-card-top');
                    var poster = el('div', 'vidazmo-sol-poster');
                    if (c.poster) {
                        var im = el('img');
                        im.src = c.poster;
                        im.alt = c.titulo;
                        im.loading = 'lazy';
                        poster.appendChild(im);
                    } else {
                        poster.appendChild(icono(c.tipo === 'tv' ? 'tv' : 'movie'));
                    }
                    top.appendChild(poster);

                    var info = el('div', 'vidazmo-sol-info');
                    info.appendChild(el('h3', 'vidazmo-sol-titulo', c.titulo + (c.anio ? ' (' + c.anio + ')' : '')));
                    var meta = el('div', 'vidazmo-sol-meta');
                    meta.appendChild(el('span', '', c.tipo === 'tv' ? 'Serie' : 'Película'));
                    if (c.jellyfinId) meta.appendChild(el('span', 'vidazmo-sol-etiqueta disponible', 'En Vidazmo'));
                    else if (c.estadoMedia === 3 || c.estadoMedia === 4) meta.appendChild(el('span', 'vidazmo-sol-etiqueta aprobada', 'En curso'));
                    else if (c.estadoMedia === 2) meta.appendChild(el('span', 'vidazmo-sol-etiqueta pendiente', 'Ya pedida'));
                    info.appendChild(meta);
                    if (c.personaje) info.appendChild(el('div', 'vidazmo-sol-meta', c.personaje));
                    top.appendChild(info);
                    card.appendChild(top);

                    var acc = el('div', 'vidazmo-sol-acciones');
                    if (c.jellyfinId) {
                        acc.appendChild(boton('vidazmo-sol-btn aprobar', 'Ver en Vidazmo', function () {
                            window.vidazmoCapas.cerrar(function () {
                                location.hash = '#/details?id=' + c.jellyfinId + '&serverId=' + api().serverId();
                            });
                        }));
                    } else {
                        var puede = c.estadoMedia !== 2 || c.tipo === 'tv';
                        var bPed = boton('vidazmo-sol-btn primario', c.estadoMedia === 2 ? 'Ya pedida' : 'Pedir', function () {
                            modalOpciones('pedir', { mediaId: c.id, tipo: c.tipo, titulo: c.titulo }, function (msg) {
                                avisar(msg);
                                bPed.textContent = 'Pedida';
                                bPed.disabled = true;
                            });
                        });
                        bPed.disabled = !puede;
                        acc.appendChild(bPed);
                    }
                    card.appendChild(acc);
                    grid.appendChild(card);
                });
                zona.appendChild(grid);
            }

            pintarCreditos();
        }).catch(function (e) {
            if (!capa.isConnected) return;
            cuerpo.textContent = '';
            errorTexto(e, 'No se ha podido cargar la filmografía.').then(function (m) { avisar(m, true); });
        });
    }

    window.vidazmoSolicitudes = {
        activo: function () { return estado.activo; },
        pendientes: function () { return estado.esAdmin ? estado.pendientes : 0; },
        refrescar: refrescarEstado,
        abrir: abrir,
        persona: abrirPersona,
        pedir: function (datos, alTerminar) {
            modalOpciones('pedir', datos, function (msg) {
                refrescarEstado();
                if (alTerminar) alTerminar(msg);
                else if (window.Dashboard && window.Dashboard.alert) window.Dashboard.alert(msg);
            });
        }
    };
})();
