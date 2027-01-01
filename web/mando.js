/* Mando del Chromecast de Vidazmo: elegir la tele, avisos de lo que pasa y el mando grande.
   La barra de abajo es la de Jellyfin, retocada. La web carga esto como un complemento más (config.json) y le pasa
   su reproductor. Si algo falla, queda lo de siempre. */
(function () {
    'use strict';
    var GUARDADA = 'vidazmoTele';
    var SEG = 10000000;
    var pm, eventos, rutas;
    var iniciado = false;
    // Hasta que la web pase lo suyo (o si no llega a hacerlo), vale la conexión que deja a la vista
    var servidores = {
        getApiClient: function () { return window.ApiClient; },
        currentApiClient: function () { return window.ApiClient; }
    };
    var cast = null; // reproductor de Chromecast de la web
    var actual = null; // el que se escucha ahora: el Chromecast u otro equipo con Jellyfin
    var estado = null; // lo último que ha contado la tele
    var recibido = 0;
    var parado = 0;
    var salto = null; // { a, desde }: adónde se ha pedido ir
    var conexion = null; // { nombre, ruta, silencio, promesa, fin }
    var pendiente = null;
    var nativo = false;
    var enviarApp = null;
    var tituloAbriendo = '';
    // null: lo que mida la tele. 0: automática. Si no, el máximo elegido
    var calidad = null;
    // Lo elegido a mano es redondo; con otra cosa, el servidor entiende que puede subir y bajar solo
    var AUTOMATICA = 99999999;
    var ORIGINAL = 100000000;
    var CALIDADES = [20, 10, 6, 4, 2.5, 1.5, 0.7];
    var saltables = { id: '', trozos: [] }; // intro, créditos… de lo que se ve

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

    function boton(clase, dibujo, texto, accion, etiqueta) {
        var b = el('button', clase);
        b.type = 'button';
        if (dibujo) b.appendChild(icono(dibujo));
        if (texto) b.appendChild(el('span', 'vidazmo-texto', texto));
        if (etiqueta) { b.title = etiqueta; b.setAttribute('aria-label', etiqueta); }
        b.addEventListener('click', accion);
        return b;
    }

    function sinRomper(f) {
        return function () {
            try { return f.apply(this, arguments); } catch (e) { console.debug('Vidazmo', e); }
        };
    }

    function reloj(ticks) {
        var s = Math.max(0, Math.floor((ticks || 0) / SEG));
        var h = Math.floor(s / 3600);
        var m = Math.floor(s / 60) % 60;
        return (h ? h + ':' + String(m).padStart(2, '0') : m) + ':' + String(s % 60).padStart(2, '0');
    }

    function esCast() { return !!actual && actual === cast; }
    function sesionCast() { return cast && cast._castPlayer && cast._castPlayer.session; }

    function nombreTele() {
        var s = esCast() && sesionCast();
        var info = pm.getPlayerInfo();
        return (s && s.receiver && s.receiver.friendlyName) || (info && !info.isLocalPlayer && (info.deviceName || info.name)) || (conexion && conexion.nombre) || 'la tele';
    }

    function guardada() {
        try { return JSON.parse(localStorage.getItem(GUARDADA)); } catch (e) { return null; }
    }

    /* ---- Pantallas que se cierran con el botón atrás ---- */
    var capas = [];
    var cerrarTodas = false;

    function abrirCapa(clase, etiqueta, alCerrar) {
        var c = el('div', clase);
        c.setAttribute('role', 'dialog');
        c.setAttribute('aria-modal', 'true');
        c.setAttribute('aria-label', etiqueta);
        document.body.appendChild(c);
        capas.push({ nodo: c, alCerrar: alCerrar, antes: document.activeElement, sitio: location.href });
        history.pushState(history.state, '', location.href);
        // En la app, el botón atrás cierra la pantalla en vez de salir
        if (window.NavigationHelper) window.NavigationHelper.goBack = function () { history.back(); };
        return c;
    }

    function cerrarCapa(despues) {
        if (!capas.length) return despues && despues();
        capas[capas.length - 1].despues = despues;
        history.back();
    }

    function cerrarCapas() {
        if (!capas.length) return;
        cerrarTodas = true;
        history.go(-capas.length);
    }

    window.vidazmoCapas = { abrir: abrirCapa, cerrar: cerrarCapa }; // para bibliotecas.js y ficha.js

    // El primero en enterarse: Jellyfin Enhanced se queda con el aviso en sus páginas y la capa no se cerraba
    window.addEventListener('popstate', function (e) {
        if (!capas.length) return;
        // Solo se cierra la capa: si Jellyfin se entera, vuelve a cargar la página. Del vídeo sí hay que salir
        if (capas[capas.length - 1].sitio === location.href && !document.querySelector('#videoOsdPage:not(.hide)')) e.stopImmediatePropagation();
        do {
            var c = capas.pop();
            c.nodo.remove();
            if (c.alCerrar) c.alCerrar();
            if (c.antes && c.antes.isConnected) c.antes.focus({ preventScroll: true });
            if (c.despues) setTimeout(c.despues, 0);
        } while (cerrarTodas && capas.length);
        cerrarTodas = false;
        if (!capas.length && window.NavigationHelper) delete window.NavigationHelper.goBack;
    }, true);

    document.addEventListener('keydown', function (e) {
        if (e.key !== 'Escape' || !capas.length) return;
        e.preventDefault();
        e.stopPropagation();
        history.back();
    }, true);

    /* Lista que sale desde abajo: devuelve dónde añadir las opciones */
    function hoja(titulo, alCerrar) {
        var fondo = abrirCapa('vidazmo-hoja', titulo, alCerrar);
        fondo.addEventListener('click', function (e) { if (e.target === fondo) cerrarCapa(); });
        var caja = el('div', 'vidazmo-hoja-caja');
        caja.appendChild(el('h2', '', titulo));
        var lista = el('div', 'vidazmo-hoja-lista');
        caja.appendChild(lista);
        fondo.appendChild(caja);
        return lista;
    }

    function opcion(lista, dibujo, texto, accion, detalle) {
        var b = boton('vidazmo-opcion', dibujo, texto, accion);
        if (detalle) b.querySelector('.vidazmo-texto').appendChild(el('small', '', detalle));
        lista.appendChild(b);
        return b;
    }

    /* ---- Aviso de abajo: qué está pasando ---- */
    var aviso = null;
    var relojAviso = 0;

    function avisar(texto, opciones) {
        var o = opciones || {};
        clearTimeout(relojAviso);
        if (!aviso) {
            aviso = el('div', 'vidazmo-aviso');
            aviso.setAttribute('role', 'status');
        }
        aviso.textContent = '';
        if (!texto) return aviso.remove();
        aviso.appendChild(o.espera ? el('span', 'vidazmo-girando') : icono(o.dibujo || 'cast_connected'));
        aviso.appendChild(el('span', 'vidazmo-aviso-texto', texto));
        if (o.boton) aviso.appendChild(boton('vidazmo-aviso-boton', '', o.boton, o.accion));
        var pie = document.querySelector('.appfooter') || document.body;
        if (aviso.parentNode !== pie) pie.insertBefore(aviso, pie.firstChild);
        if (o.dura) relojAviso = setTimeout(avisar, o.dura);
    }

    /* ---- Conectar ---- */
    function conectando(datos) {
        if (conexion) return conexion;
        var c = datos || {};
        c.promesa = new Promise(function (bien, mal) {
            c.fin = function (ok) {
                if (conexion !== c) return;
                conexion = null;
                clearTimeout(c.reloj);
                if (ok) bien(); else mal(new Error('sin conexión'));
            };
        });
        c.promesa.catch(function () { /* se avisa aparte */ });
        c.reloj = setTimeout(function () { fallo(); }, 40000);
        conexion = c;
        pintarConexion();
        return c;
    }

    function pintarConexion() {
        if (!conexion || conexion.silencio) return;
        // La lista de Android o del navegador no dice qué tele se ha tocado
        if (conexion.nombre) avisar('Conectando con ' + conexion.nombre + '…', { espera: true });
        else avisar('Conectando con la tele…', { espera: true });
    }

    function fallo(anterior) {
        var c = anterior || conexion;
        if (!c) return;
        c.fallida = true;
        c.fin(false);
        pendiente = null;
        if (c.silencio || !c.ruta) return avisar();
        avisar('No se ha podido conectar con ' + c.nombre, {
            dibujo: 'error_outline', dura: 9000, boton: 'Reintentar', accion: function () { conectar(c.ruta, false, c.seguir); }
        });
    }

    /* ---- De lo que se está viendo en el móvil a la tele ----
       Jellyfin espera a conectar para parar el móvil, de una lista manda siempre el primero y, con el reproductor
       de la app, empieza desde cero. Se hace aquí: el móvil para ya y la tele sigue por el mismo punto. */
    var ultimoMovil = null;

    function espera(ms) { return new Promise(function (r) { setTimeout(r, ms); }); }

    function llevarseLoDelMovil() {
        var local = pm.getCurrentPlayer();
        if (!local || local.id === 'exoplayer') return llevarseLoUltimo();
        if (!local.isLocalPlayer) return Promise.resolve(null);
        var s = pm.getPlayerState(local);
        var item = s.NowPlayingItem;
        if (!item || !item.Id) return Promise.resolve(null);
        var p = s.PlayState || {};
        pm.pause(local);
        return pm.getPlaylist(local).then(function (lista) {
            var sitio = lista.map(function (i) { return i.Id; }).indexOf(item.Id);
            var seguir = {
                items: sitio < 0 ? [item] : lista.slice(),
                serverId: item.ServerId,
                startIndex: Math.max(sitio, 0),
                startPositionTicks: Math.floor(p.PositionTicks || 0)
            };
            if (p.MediaSourceId) seguir.mediaSourceId = p.MediaSourceId;
            if (p.AudioStreamIndex != null) seguir.audioStreamIndex = p.AudioStreamIndex;
            if (p.SubtitleStreamIndex != null) seguir.subtitleStreamIndex = p.SubtitleStreamIndex;
            return Promise.resolve(pm.stop(local)).then(function () { return seguir; });
        });
    }

    /* El reproductor de la app no le cuenta a la web por dónde va, ni si se ha cerrado: se pregunta al servidor */
    function llevarseLoUltimo() {
        if (!ultimoMovil) return Promise.resolve(null);
        var app = window.NativePlayer && window.NativePlayer.isEnabled() ? window.NativePlayer : null;
        var a = servidores.getApiClient(ultimoMovil.servidor) || servidores.currentApiClient();
        var yo = a.getCurrentUserId();
        return Promise.all([a.getJSON(a.getUrl('Sessions')), a.getJSON(a.getUrl('GetUtcTime'))]).then(function (r) {
            var mias = r[0].filter(function (s) { return s.UserId === yo && (app ? s.DeviceName === a.deviceName() : s.DeviceId === a.deviceId()); });
            var viendo = app && mias.filter(function (s) { return s.NowPlayingItem && s.NowPlayingItem.MediaType === 'Video'; })[0];
            if (viendo) {
                app.stopPlayer();
                // Al parar, la app apunta el sitio exacto
                return espera(900).then(function () { return [viendo.NowPlayingItem.Id, viendo.PlayState && viendo.PlayState.PositionTicks]; });
            }
            var ahora = Date.parse(r[1].RequestReceptionTime);
            // Lo normal: se sale del vídeo para buscar el botón. Pasado un rato ya no se quiere seguir con eso
            var hacePoco = mias.some(function (s) { return ahora - Date.parse(s.LastPlaybackCheckIn) < 120000; });
            return hacePoco ? [ultimoMovil.id, 0] : null;
        }).then(function (v) {
            if (!v) return null;
            return a.getItem(yo, v[0]).then(function (item) {
                if (item.MediaType !== 'Video') return null;
                var punto = item.UserData && item.UserData.PlaybackPositionTicks || v[1];
                return punto ? { items: [item], serverId: item.ServerId, startPositionTicks: punto } : null;
            });
        });
    }

    function seguirEnTele(c) {
        c.buscando = true;
        var turno = pendiente;
        Promise.resolve().then(llevarseLoDelMovil).then(function (seguir) {
            c.buscando = false;
            ultimoMovil = null;
            // Si mientras tanto se ha elegido otra cosa, manda eso
            if (!seguir || pendiente !== turno || estado || tituloAbriendo) return;
            c.seguir = seguir;
            if (conexion === c || actual) pm.play(seguir);
            else if (c.fallida) fallo(c);
        }).catch(function (e) { c.buscando = false; console.debug('Vidazmo', e); });
    }

    function conectar(ruta, silencio, seguir) {
        pm.getTargets().then(function (destinos) {
            var d = destinos.filter(function (t) { return t.playerName === (cast && cast.name); })[0];
            if (!d) {
                if (!silencio) avisar('La tele no responde. Prueba otra vez', { dibujo: 'error_outline', dura: 5000 });
                return;
            }
            // Jellyfin pone aquí el nombre antes de saberlo, y su botón de arriba se quedaba en "Google Cast"
            if (ruta) d.deviceName = ruta.name;
            var c = conectando({ nombre: ruta && ruta.name, ruta: ruta, silencio: silencio, destino: d, seguir: seguir });
            if (seguir) pm.play(seguir); else if (!silencio) seguirEnTele(c);
            pm.trySetActivePlayer(d.playerName, d);
        }).catch(function (e) { console.debug('Vidazmo', e); });
    }

    /* La app pide "elegir tele" y Android abre su lista. Como ya se ha elegido aquí, se va directo a esa */
    function engancharApp() {
        var app = window.NativeShell;
        if (!app || !app.execCast || enviarApp) return;
        enviarApp = app.execCast.bind(app);
        app.execCast = function (accion, datos, respuesta) {
            var ruta = conexion && conexion.ruta;
            if (accion === 'requestSession' && ruta && !nativo) return enviarApp('selectRoute', [ruta.id], respuesta);
            nativo = false;
            return enviarApp(accion, datos, respuesta);
        };
    }

    function buscarTeles(alCambiar) {
        if (!enviarApp) return function () { /* nada que parar */ };
        var activo = true;
        enviarApp('startRouteScan', [], function (error, teles) {
            if (activo && !error && teles) alCambiar(teles);
        });
        return function () {
            if (!activo) return;
            activo = false;
            enviarApp('stopRouteScan', [], function () { /* parado */ });
        };
    }

    /* ---- Menú del botón de la tele ---- */
    function elegirTele() {
        var parar;
        var lista = hoja('¿Dónde quieres verlo?', function () { parar(); clearTimeout(tarde); });
        var teles = el('div');
        var otros = el('div');
        lista.appendChild(teles);
        lista.appendChild(otros);
        function buscando(texto) {
            teles.textContent = '';
            var p = el('p', 'vidazmo-hoja-texto', texto);
            teles.appendChild(p);
        }
        var tarde = setTimeout(function () {
            if (teles.querySelector('button')) return;
            buscando('No encuentro ninguna tele. El móvil y la tele tienen que estar en la misma wifi.');
            opcion(teles, 'cast', 'Buscar con la lista de Android', function () {
                cerrarCapa(function () { nativo = true; conectar(null, false); });
            });
        }, 7000);
        parar = buscarTeles(function (encontradas) {
            if (!encontradas.length) return;
            teles.textContent = '';
            encontradas.forEach(function (t) {
                opcion(teles, t.isCastGroup ? 'speaker_group' : 'tv', t.name, function () {
                    cerrarCapa(function () { conectar(t, false); });
                });
            });
        });
        if (enviarApp) buscando('Buscando teles…'); else clearTimeout(tarde);
        pm.getTargets().then(function (destinos) {
            var quedan = destinos.filter(function (t) { return !t.isLocalPlayer; });
            quedan.forEach(function (t) {
                if (cast && t.playerName === cast.name) {
                    if (!enviarApp) opcion(teles, 'cast', 'Chromecast', function () { cerrarCapa(); conectar(null, false); }, 'El navegador te deja elegir la tele');
                    return;
                }
                if (!otros.firstChild) otros.appendChild(el('h3', '', 'Con Jellyfin abierto ahora'));
                opcion(otros, 'devices', t.name, function () {
                    cerrarCapa(function () { pm.trySetActivePlayer(t.playerName, t); });
                }, t.appName);
            });
            if (!enviarApp && !quedan.length) buscando('No encuentro ninguna tele.');
        }).catch(function (e) { console.debug('Vidazmo', e); });
    }

    function menuConectada() {
        var lista = hoja(nombreTele());
        lista.appendChild(el('p', 'vidazmo-hoja-texto', estado ? 'Viendo ' + titulos(estado.NowPlayingItem)[0] : 'Conectada. Elige algo y se verá allí.'));
        if (estado) opcion(lista, 'settings_remote', 'Abrir el mando', function () { cerrarCapa(abrirMando); });
        if (enviarApp && esCast()) {
            var si = guardada();
            var nombre = nombreTele();
            var fila = opcion(lista, si && si.name === nombre ? 'check_box' : 'check_box_outline_blank', 'Conectar siempre a esta tele', function () {
                var poner = fila.getAttribute('aria-checked') !== 'true';
                if (poner) localStorage.setItem(GUARDADA, JSON.stringify({ id: rutaDe(nombre), name: nombre }));
                else localStorage.removeItem(GUARDADA);
                fila.setAttribute('aria-checked', String(poner));
                fila.firstChild.className = 'material-icons ' + (poner ? 'check_box' : 'check_box_outline_blank');
            }, 'Al abrir la app, la tele puede encenderse sola');
            fila.setAttribute('role', 'checkbox');
            fila.setAttribute('aria-checked', String(!!si && si.name === nombre));
        }
        opcion(lista, 'cancel', 'Dejar de enviar', function () { cerrarCapa(dejarDeEnviar); });
    }

    var ultimaRuta = null;
    function rutaDe(nombre) { return ultimaRuta && ultimaRuta.name === nombre ? ultimaRuta.id : null; }

    function dejarDeEnviar() {
        var era = actual;
        var nombre = nombreTele();
        if (era && era === cast) era.endSession();
        olvidar();
        pm.setDefaultPlayerActive();
        avisar('Ya no se envía a ' + nombre, { dibujo: 'cast', dura: 3000 });
    }

    /* Al abrir la app, si se ha pedido: solo cuando esa tele aparece, y sin molestar si no está */
    function conectarSola() {
        var g = guardada();
        if (!g || !enviarApp) return;
        var vueltas = 0;
        var espera = setInterval(function () {
            if (++vueltas > 20 || sesionCast() || conexion) return clearInterval(espera);
            // Se deja un momento por si ya había una sesión en marcha y la app la recupera
            if (vueltas < 4 || !cast || !cast._castPlayer.isInitialized || !cast._castPlayer.hasReceivers) return;
            clearInterval(espera);
            var parar = buscarTeles(function (teles) {
                var t = teles.filter(function (x) { return g.id && x.id === g.id; })[0]
                    || teles.filter(function (x) { return x.name === g.name; })[0];
                if (!t) return;
                parar();
                if (!sesionCast() && !conexion) conectar(t, true);
            });
            setTimeout(function () { parar(); }, 10000);
        }, 1000);
    }

    /* ---- Lo que cuenta la tele ---- */
    function titulos(item) {
        var i = item || {};
        if (i.Type !== 'Episode') return [i.Name || '', i.Artists && i.Artists.length ? i.Artists.join(', ') : String(i.ProductionYear || '')];
        var n = i.ParentIndexNumber != null && i.IndexNumber != null ? 'T' + i.ParentIndexNumber + ':E' + i.IndexNumber + ' · ' : '';
        return [i.SeriesName || i.Name || '', n + (i.Name || '')];
    }

    function anotar(nuevo) {
        if (!nuevo || !nuevo.NowPlayingItem || !nuevo.NowPlayingItem.Name) return;
        var empieza = !estado;
        // Tras un salto aún llegan avisos con el sitio de antes: no se les hace caso
        if (salto && !empieza && nuevo.PlayState) {
            var cerca = Math.abs(nuevo.PlayState.PositionTicks - salto.a) < 8 * SEG;
            if (cerca || Date.now() - salto.desde > 6000) salto = null;
            else nuevo = Object.assign({}, nuevo, { PlayState: Object.assign({}, nuevo.PlayState, { PositionTicks: salto.a }) });
        }
        estado = nuevo;
        recibido = Date.now();
        parado = 0;
        if (tituloAbriendo) { tituloAbriendo = ''; avisar(); }
        var raiz = document.documentElement;
        raiz.classList.add('vidazmo-enviando');
        raiz.classList.toggle('vidazmo-sin-siguiente', !nuevo.NextMediaType && nuevo.NowPlayingItem.MediaType === 'Video');
        raiz.style.setProperty('--vidazmo-tele', JSON.stringify('Enviando a ' + nombreTele()));
        // En las series, la barra oficial busca la carátula en un dato que la tele no manda
        var cartel = imagen(nuevo.NowPlayingItem, 200);
        raiz.classList.toggle('vidazmo-cartel', !!cartel);
        raiz.style.setProperty('--vidazmo-cartel', cartel ? 'url(' + JSON.stringify(cartel) + ')' : 'none');
        if (empieza) avisar();
        buscarSaltables(nuevo.NowPlayingItem);
        pintarMando();
    }

    function olvidar() {
        estado = null;
        salto = null;
        tituloAbriendo = '';
        document.documentElement.classList.remove('vidazmo-enviando', 'vidazmo-sin-siguiente');
        if (mando) cerrarCapas();
    }

    function alAvanzar(e, s) { anotar(s && s.NowPlayingItem ? s : actual && actual.getPlayerState && actual.getPlayerState()); }

    function alParar(e, s) {
        if (s && s.NextMediaType) return;
        parado = Date.now();
        // Al cambiar de idioma la tele para y vuelve a arrancar: no se cierra el mando hasta estar seguros
        setTimeout(function () { if (parado) olvidar(); }, 2500);
    }

    var OIR = ['playbackstart', 'statechange', 'timeupdate', 'pause', 'unpause', 'volumechange'];

    var alCambiarReproductor = sinRomper(function () {
        var nuevo = pm.getCurrentPlayer();
        if (nuevo && nuevo.isLocalPlayer) nuevo = null;
        if (nuevo === actual) return;
        if (actual) {
            OIR.forEach(function (n) { eventos.off(actual, n, alAvanzar); });
            eventos.off(actual, 'playbackstop', alParar);
            olvidar();
        }
        actual = nuevo;
        if (!nuevo) return;
        OIR.forEach(function (n) { eventos.on(nuevo, n, alAvanzar); });
        eventos.on(nuevo, 'playbackstop', alParar);
        if (nuevo.getPlayerState) anotar(nuevo.getPlayerState());
        if (!estado && !conexion) avisar('Conectado a ' + nombreTele() + '. Elige qué ver', { dura: 6000 });
    });

    /* La web saluda a la tele al conectar y al empezar cada vídeo, y la tele contesta "parado" aunque siga
       reproduciendo. Por eso la barra de abajo salía y se escondía al momento. */
    function arreglarSaludo(reproductor) {
        var c = reproductor._castPlayer;
        var saludo = 0;
        var visto = 0;
        var oido = 0;
        var comprobando = 0;
        var preguntado = 0;
        var oir = c.messageListener;
        var enviar = c.sendMessage;
        c.sendMessage = function (m) {
            if (m && m.command === 'Identify') saludo = Date.now();
            // Si se para desde aquí, el "parado" que llegue es de verdad y no la respuesta al saludo
            if (m && m.command === 'Stop') saludo = 0;
            return enviar.apply(this, arguments);
        };
        /* La tele no recibe la sesión del móvil, sino un pase que solo vale para lo que se le manda y caduca al acabar.
           Si no se consigue, no se envía nada: nunca la sesión */
        var ANADEN = /^(PlayNext|PlayLast|DisplayContent)$/;
        var EMPIEZAN = /^(PlayNow|Shuffle|InstantMix)$/;
        var cola = Promise.resolve();
        var mandar = c.sendMessageInternal;
        var ultimoPase = null; // por si el móvil no deja guardarlo (memoria llena)
        var reconectado = 0;
        /* Un corte corto no puede tirar el envío: al empezar algo se pide hasta tres veces */
        function pedirPase(a, datos, veces) {
            var reloj;
            return Promise.race([
                a.ajax({ type: 'POST', url: a.getUrl('Vidazmo/Tele/Pase'), contentType: 'application/json', dataType: 'json', data: datos }),
                new Promise(function (_, mal) { reloj = setTimeout(function () { mal(new Error('sin respuesta')); }, 8000); })
            ]).then(function (r) { clearTimeout(reloj); return r; }, function (e) {
                clearTimeout(reloj);
                if (veces < 2 || (e && e.status >= 400 && e.status < 500)) throw e;
                return espera(1000).then(function () { return pedirPase(a, datos, veces - 1); });
            });
        }
        function motivo(e) {
            if (e && e.suelta) return 'se ha perdido la conexión con ella';
            if (e && e.status) return 'el servidor ha contestado ' + e.status;
            if (e && (e.message === 'sin respuesta' || /fetch|network/i.test(e.message || ''))) return 'el servidor no contesta';
            return String((e && (e.message || e.name)) || e || 'motivo desconocido').slice(0, 80);
        }
        function noEnviado(m, e) {
            tituloAbriendo = '';
            var o = m.options || {};
            // La app puede volver a la misma tele sin preguntar. Una vez, para no quedarse dando vueltas
            if (e && e.suelta && enviarApp && ultimaRuta && !conexion && m.command === 'PlayNow' && o.items && o.items.length && Date.now() - reconectado > 60000) {
                reconectado = Date.now();
                return conectar(ultimaRuta, false, Object.assign({}, o, { serverId: m.serverId }));
            }
            avisar('No se ha podido enviar a la tele: ' + motivo(e), { dibujo: 'error_outline', dura: 12000 });
        }
        function pase(m) {
            var sesion = c.session && c.session.sessionId;
            var g = ultimoPase || {};
            try { g = ultimoPase || JSON.parse(localStorage.getItem('vidazmo-pase') || '{}'); } catch (e) { /* se pide otro */ }
            if (g.sesion !== sesion || g.servidor !== m.serverId || g.usuario !== m.userId) g = {};
            var nuevo = EMPIEZAN.test(m.command);
            var o = m.options || {};
            var ids = nuevo || ANADEN.test(m.command) ? (o.items || []).map(function (i) { return i.Id; }).concat(o.ItemId || []) : [];
            if (g.pase && !ids.length && m.command !== 'Identify' && Date.now() - g.visto < 600000) return Promise.resolve(g.pase);
            if (!nuevo && estado && estado.NowPlayingItem) ids.push(estado.NowPlayingItem.Id);
            var a = servidores.getApiClient(m.serverId) || servidores.currentApiClient();
            return pedirPase(a, JSON.stringify({ Ids: ids, Anterior: g.pase || null, Sumar: !nuevo }), nuevo ? 3 : 1).then(function (r) {
                ultimoPase = { pase: r.pase, sesion: sesion, servidor: m.serverId, usuario: m.userId, visto: Date.now() };
                try { localStorage.setItem('vidazmo-pase', JSON.stringify(ultimoPase)); } catch (e) { console.debug('Vidazmo', e); }
                return r.pase;
            })
                // Con el móvil sin conexión se puede seguir mandando en la tele: vale el que ya tenía
                .catch(function (e) {
                    if (nuevo || ANADEN.test(m.command)) throw e;
                    if (g.pase || m.command === 'Stop') return g.pase || 'sin-pase';
                    throw e;
                });
        }
        c.sendMessageInternal = function (m) {
            var esto = this;
            if (calidad !== null) m.maxBitrate = calidad || AUTOMATICA;
            // Sin decirle nada, la tele pone los subtítulos sobre un fondo negro
            if (m.subtitleAppearance) m.subtitleAppearance = Object.assign({}, { textBackground: 'transparent', dropShadow: '' }, m.subtitleAppearance);
            var turno = cola.then(function () { return pase(m); }).then(function (p) {
                m.accessToken = p;
                if (!c.session) throw Object.assign(new Error('tele suelta'), { suelta: true });
                return mandar.call(esto, m);
            });
            cola = turno.catch(function (e) {
                console.warn('Vidazmo', e);
                if (EMPIEZAN.test(m.command)) noEnviado(m, e);
            });
            return cola;
        };
        c.messageListener = function (canal, mensaje) {
            var todo = [].slice.call(arguments);
            try {
                var m = typeof mensaje === 'string' ? JSON.parse(mensaje) : mensaje;
                oido = Date.now();
                // Nuestro reproductor de la tele dice qué calidad tiene puesta: puede haberse elegido allí
                if (m.data && typeof m.data.VidazmoCalidad === 'number') calidad = m.data.VidazmoCalidad;
                if (m.type === 'playbackstop') {
                    if (Date.now() - saludo < 5000) {
                        m.type = 'playbackprogress';
                        saludo = 0;
                        // Podría haber terminado justo ahora: si luego no dice nada más, se le vuelve a preguntar
                        if (!comprobando) {
                            var ultimo = Date.now();
                            comprobando = setTimeout(function () {
                                comprobando = 0;
                                if (oido <= ultimo + 1500) reproductor.vidazmoPreguntar(true);
                            }, 7000);
                        }
                    } else visto = Date.now();
                }
                if (m.type === 'playbackerror' || m.type === 'connectionerror') { tituloAbriendo = ''; avisar(); }
                // Si la web se había quedado sin saber qué suena, así vuelve a pintar la barra
                if (m.type === 'playbackprogress' && m.data && m.data.NowPlayingItem && Date.now() - visto > 3000
                    && reproductor.lastPlayerData && !reproductor.lastPlayerData.NowPlayingItem) reproductor.lastPlayerData = null;
                todo[1] = m;
            } catch (e) { console.debug('Vidazmo', e); }
            return oir.apply(this, todo);
        };
        // Con el móvil guardado no llegan los avisos: al volver se pregunta, y si nadie contesta es que ha terminado
        reproductor.vidazmoPreguntar = function (otraVez) {
            if (!c.session || !estado) return;
            var desde = Date.now();
            if (otraVez) { clearTimeout(comprobando); comprobando = setTimeout(function () { comprobando = 0; }, 8000); }
            c.sendMessage({ options: {}, command: 'Identify' });
            setTimeout(function () {
                // Sin el siguiente capítulo: si no contesta, ya no hay nada que siga
                if (esCast() && estado && recibido < desde) eventos.trigger(c, 'playbackstop', [Object.assign({}, estado, { NextMediaType: null })]);
            }, 8000);
        };
        // Reproduciendo, la tele da señales cada pocos segundos. Si calla, se comprueba que sigue ahí
        setInterval(function () {
            if (document.hidden || !esCast() || !estado || comprobando) return;
            var callada = Date.now() - Math.max(oido, preguntado);
            if (callada < ((estado.PlayState || {}).IsPaused ? 60000 : 30000)) return;
            preguntado = Date.now();
            reproductor.vidazmoPreguntar(true);
        }, 5000);
    }

    /* ---- Reproducir: nunca en el móvil si se está conectando con la tele ---- */
    function apuntarMovil(o) {
        var n = o.startIndex || 0;
        var item = o.items && o.items[n];
        ultimoMovil = { id: item ? item.Id : (o.ids || [])[n], servidor: item ? item.ServerId : o.serverId };
    }

    function engancharReproducir() {
        ['play', 'shuffle', 'instantMix'].forEach(function (nombre) {
            var antes = pm[nombre];
            pm[nombre] = function () {
                var esto = this;
                var datos = arguments;
                function ya() {
                    if (actual && nombre === 'play') abriendo(datos[0]);
                    if (!actual && nombre === 'play') apuntarMovil(datos[0] || {});
                    return antes.apply(esto, datos);
                }
                if (!conexion || conexion.silencio) return ya();
                var turno = pendiente = {};
                avisar('Conectando con ' + (conexion.nombre || 'la tele') + '… ' + (datos[0] && datos[0] === conexion.seguir ? 'Seguirá allí' : 'Empezará allí'), { espera: true });
                return conexion.promesa.then(function () {
                    // Si se ha tocado otra cosa mientras tanto, manda la última
                    if (pendiente !== turno) return;
                    pendiente = null;
                    return ya();
                }, function () { /* ya se ha avisado */ });
            };
        });
    }

    function abriendo(o) {
        var item = o && o.items && o.items[0];
        tituloAbriendo = (item && titulos(item)[0]) || 'el vídeo';
        avisar('Abriendo ' + tituloAbriendo + ' en ' + nombreTele() + '…', { espera: true });
        relojAviso = setTimeout(function () {
            if (!tituloAbriendo) return;
            tituloAbriendo = '';
            avisar(nombreTele() + ' tarda en responder', { dibujo: 'error_outline', dura: 6000 });
        }, 45000);
    }

    /* ---- Mando grande ---- */
    var mando = null;

    function posicion() {
        var p = (estado && estado.PlayState) || {};
        var t = p.PositionTicks || 0;
        if (!p.IsPaused && !parado) t += Math.min(Date.now() - recibido, 5000) * 10000;
        var dura = estado && estado.NowPlayingItem.RunTimeTicks;
        return dura ? Math.min(t, dura) : t;
    }

    function saltar(ticks) {
        if (!actual || !estado) return;
        var dura = estado.NowPlayingItem.RunTimeTicks || Infinity;
        var t = Math.round(Math.min(Math.max(0, ticks), Math.max(0, dura - 5 * SEG)));
        actual.seek(t);
        estado.PlayState = Object.assign({}, estado.PlayState, { PositionTicks: t });
        recibido = Date.now();
        salto = { a: t, desde: Date.now() };
        pintarTiempo();
    }

    function volumen() {
        var s = esCast() && sesionCast();
        var v = s && s.receiver && s.receiver.volume;
        if (v && v.level != null) return { nivel: Math.round(v.level * 100), mudo: !!v.muted };
        var p = (estado && estado.PlayState) || {};
        return { nivel: p.VolumeLevel == null ? 100 : p.VolumeLevel, mudo: !!p.IsMuted };
    }

    function ponerMudo(si) {
        var s = esCast() && sesionCast();
        // La tele no atiende la orden de silencio de la web: hay que pedírselo al Chromecast
        if (s) s.setReceiverMuted(si, function () { setTimeout(pintarVolumen, 200); }, function () { /* sin cambios */ });
        else pm.toggleMute(actual);
    }

    function pistas(tipo) {
        return ((estado && estado.NowPlayingItem.MediaStreams) || []).filter(function (s) { return s.Type === tipo; });
    }

    /* La tele manda los nombres en inglés: "English - SUBRIP - External" */
    function nombrePista(s) {
        var nombre = '';
        try {
            if (s.Language && s.Language !== 'und') nombre = new Intl.DisplayNames(['es'], { type: 'language', fallback: 'none' }).of(s.Language) || '';
        } catch (e) { /* idioma mal escrito en el archivo */ }
        if (!nombre) return [s.DisplayTitle || 'Pista ' + s.Index, ''];
        var mas = [s.Title, s.IsForced && 'solo lo imprescindible', s.IsHearingImpaired && 'para sordos', s.ChannelLayout];
        return [nombre.charAt(0).toUpperCase() + nombre.slice(1), mas.filter(Boolean).join(' · ')];
    }

    function elegirPista(tipo) {
        var audio = tipo === 'Audio';
        var p = estado.PlayState || {};
        var puesta = audio ? p.AudioStreamIndex : p.SubtitleStreamIndex;
        var lista = hoja(audio ? 'Audio' : 'Subtítulos');
        function fila(texto, indice, marcada, detalle) {
            var b = opcion(lista, marcada ? 'check' : 'vidazmo-hueco', texto, function () {
                cerrarCapa(function () {
                    if (marcada || !actual || !estado) return;
                    actual[audio ? 'setAudioStreamIndex' : 'setSubtitleStreamIndex'](indice);
                    estado.PlayState = Object.assign({}, estado.PlayState);
                    estado.PlayState[audio ? 'AudioStreamIndex' : 'SubtitleStreamIndex'] = indice;
                    pintarMando();
                });
            }, detalle);
            if (marcada) b.setAttribute('aria-current', 'true');
        }
        if (!audio) fila('Sin subtítulos', -1, puesta == null || puesta === -1);
        pistas(tipo).forEach(function (s) { 
            var n = nombrePista(s);
            fila(n[0], s.Index, s.Index === puesta, n[1]);
        });
    }

    function mbps(n) { return String(Math.round(n / 100000) / 10).replace('.', ',') + ' Mb/s'; }

    /* La tele no atiende la orden de cambiar de calidad. Sí toma el máximo que venga en cualquier otra, y al pedirle el
       audio que ya tiene puesto vuelve a abrir el vídeo por donde iba */
    function ponerCalidad(nueva) {
        if (!esCast() || !estado) return;
        calidad = nueva;
        var t = posicion();
        actual.setAudioStreamIndex((estado.PlayState || {}).AudioStreamIndex);
        estado.PlayState = Object.assign({}, estado.PlayState, { PositionTicks: t });
        recibido = Date.now();
        avisar('Cambiando la calidad…', { espera: true, dura: 4000 });
    }

    function elegirCalidad() {
        var video = pistas('Video')[0] || {};
        var lista = hoja('Calidad');
        function fila(texto, valor, detalle) {
            var marcada = (calidad || 0) === valor;
            var b = opcion(lista, marcada ? 'check' : 'vidazmo-hueco', texto, function () {
                cerrarCapa(function () { if (!marcada) ponerCalidad(valor); });
            }, detalle);
            if (marcada) b.setAttribute('aria-current', 'true');
            return b;
        }
        var auto = fila('Automática', 0, 'Baja y sube sola según la conexión');
        fila('Original', ORIGINAL, (video.BitRate ? mbps(video.BitRate) + ' · ' : '') + 'No baja aunque se pare');
        CALIDADES.forEach(function (c) {
            var n = Math.round(c * 1000000);
            if (!video.BitRate || n < video.BitRate * 0.95) fila('Hasta ' + mbps(n), n);
        });
        // Lo que está llegando ahora, que solo lo sabe el servidor
        var item = estado.NowPlayingItem;
        var a = servidores.getApiClient(item.ServerId) || servidores.currentApiClient();
        a.getJSON(a.getUrl('Sessions')).then(function (todas) {
            var s = todas.filter(function (x) { return x.Client === 'Chromecast' && x.NowPlayingItem && x.NowPlayingItem.Id === item.Id; })[0];
            if (!s) return;
            var t = s.TranscodingInfo;
            var ahora = t && !t.IsVideoDirect && t.Bitrate ? mbps(t.Bitrate) : 'original';
            auto.querySelector('small').textContent = 'Ahora: ' + ahora + '. Baja y sube sola según la conexión';
        }).catch(function (e) { console.debug('Vidazmo', e); });
    }

    /* ---- Saltar intro, créditos… Los busca el servidor (Intro Skipper) ---- */
    var NOMBRES = { Intro: 'Saltar intro', Outro: 'Saltar créditos', Recap: 'Saltar resumen', Preview: 'Saltar avance', Commercial: 'Saltar anuncios' };

    function buscarSaltables(item) {
        if (saltables.id === item.Id) return;
        var estos = saltables = { id: item.Id, trozos: [] };
        if (item.MediaType !== 'Video') return;
        var a = servidores.getApiClient(item.ServerId) || servidores.currentApiClient();
        a.getJSON(a.getUrl('MediaSegments/' + item.Id)).then(function (r) {
            estos.trozos = (r.Items || []).filter(function (s) { return NOMBRES[s.Type] && s.EndTicks - s.StartTicks > 3 * SEG; });
        }).catch(function (e) { console.debug('Vidazmo', e); });
    }

    function saltableAhora() {
        var va = posicion();
        return saltables.trozos.filter(function (s) { return va >= s.StartTicks && va < s.EndTicks - 2 * SEG; })[0];
    }

    /* Unos créditos que llegan hasta el final, con otro capítulo detrás: se pasa a ese */
    function pasaAlSiguiente(s) {
        var dura = estado.NowPlayingItem.RunTimeTicks;
        return s.Type === 'Outro' && !!estado.NextMediaType && !!dura && s.EndTicks > dura - 15 * SEG;
    }

    function saltarTrozo() {
        var s = estado && saltableAhora();
        if (!s) return;
        if (pasaAlSiguiente(s)) pm.nextTrack(actual); else saltar(s.EndTicks);
    }

    function abrirMando() {
        if (mando || !estado) return;
        var m = abrirCapa('vidazmo-mando', 'Mando de la tele', function () {
            clearInterval(m.reloj);
            mando = null;
        });
        var q = m.partes = {};
        function mas(padre, nodo, nombre) { padre.appendChild(nodo); if (nombre) q[nombre] = nodo; return nodo; }
        mas(m, el('div', 'vidazmo-mando-fondo'), 'fondo');
        var dentro = mas(m, el('div', 'vidazmo-mando-dentro'));

        var cabeza = mas(dentro, el('div', 'vidazmo-mando-cabeza'));
        var bajar = mas(cabeza, boton('vidazmo-redondo', 'expand_more', '', function () { cerrarCapa(); }, 'Cerrar el mando'));
        mas(cabeza, el('div', 'vidazmo-mando-tele'), 'tele');
        mas(cabeza, boton('vidazmo-redondo', 'more_vert', '', menuConectada, 'Opciones de la tele'));

        var portada = mas(dentro, el('div', 'vidazmo-mando-portada'));
        mas(portada, el('img'), 'imagen').alt = '';

        var abajo = mas(dentro, el('div', 'vidazmo-mando-abajo'));
        mas(abajo, el('h1'), 'titulo');
        mas(abajo, el('p', 'vidazmo-mando-detalle'), 'detalle');

        mas(abajo, boton('vidazmo-pastilla vidazmo-saltar', 'skip_next', 'Saltar intro', saltarTrozo), 'saltar').hidden = true;
        var barra = mas(abajo, el('input', 'vidazmo-barra'), 'barra');
        barra.type = 'range';
        barra.min = 0;
        barra.max = 1000;
        barra.setAttribute('aria-label', 'Tiempo');
        var tiempos = mas(abajo, el('div', 'vidazmo-mando-tiempos'));
        mas(tiempos, el('span'), 'va');
        mas(tiempos, el('span'), 'queda');
        barra.addEventListener('input', function () {
            q.arrastra = true;
            q.va.textContent = reloj(barra.value / 1000 * (estado ? estado.NowPlayingItem.RunTimeTicks : 0));
            barra.style.setProperty('--lleno', barra.value / 10 + '%');
        });
        barra.addEventListener('change', function () {
            q.arrastra = false;
            if (estado) saltar(barra.value / 1000 * estado.NowPlayingItem.RunTimeTicks);
        });

        var botones = mas(abajo, el('div', 'vidazmo-mando-botones'));
        mas(botones, boton('vidazmo-redondo', 'skip_previous', '', function () { pm.previousTrack(actual); }, 'Anterior'), 'anterior');
        mas(botones, boton('vidazmo-redondo vidazmo-salto', 'replay_10', '', function () { saltar(posicion() - 10 * SEG); }, 'Atrás 10 segundos'));
        mas(botones, boton('vidazmo-redondo vidazmo-pausa', 'pause', '', function () {
            if (!estado) return;
            var parar = !(estado.PlayState || {}).IsPaused;
            var va = posicion();
            if (parar) actual.pause(); else actual.unpause();
            estado.PlayState = Object.assign({}, estado.PlayState, { IsPaused: parar, PositionTicks: va });
            recibido = Date.now();
            pintarMando();
        }, 'Pausa'), 'pausa');
        mas(botones, boton('vidazmo-redondo vidazmo-salto', 'forward_30', '', function () { saltar(posicion() + 30 * SEG); }, 'Adelante 30 segundos'));
        mas(botones, boton('vidazmo-redondo', 'skip_next', '', function () { pm.nextTrack(actual); }, 'Siguiente'), 'siguiente');

        var sonido = mas(abajo, el('div', 'vidazmo-mando-volumen'));
        mas(sonido, boton('vidazmo-redondo', 'volume_up', '', function () { ponerMudo(!volumen().mudo); }, 'Silencio'), 'mudo');
        var nivel = mas(sonido, el('input', 'vidazmo-barra'), 'nivel');
        nivel.type = 'range';
        nivel.min = 0;
        nivel.max = 100;
        nivel.setAttribute('aria-label', 'Volumen de la tele');
        var ultimo = 0;
        var luego = 0;
        function subir() {
            clearTimeout(luego);
            ultimo = Date.now();
            if (actual) actual.setVolume(Number(nivel.value));
        }
        nivel.addEventListener('input', function () {
            q.volumen = Date.now();
            nivel.style.setProperty('--lleno', nivel.value + '%');
            clearTimeout(luego);
            // La tele no aguanta una orden por cada píxel
            if (Date.now() - ultimo > 250) subir(); else luego = setTimeout(subir, 250);
        });

        var fila = mas(abajo, el('div', 'vidazmo-mando-fila'));
        mas(fila, boton('vidazmo-pastilla', 'audiotrack', 'Audio', function () { elegirPista('Audio'); }), 'audio');
        mas(fila, boton('vidazmo-pastilla', 'closed_caption', 'Subtítulos', function () { elegirPista('Subtitle'); }), 'subtitulos');
        mas(fila, boton('vidazmo-pastilla', 'high_quality', 'Calidad', elegirCalidad), 'calidad');
        mas(fila, boton('vidazmo-pastilla', 'cancel', 'Dejar de enviar', dejarDeEnviar), 'dejar');

        mando = m;
        m.reloj = setInterval(pintarTiempo, 500);
        pintarMando();
        bajar.focus({ preventScroll: true });
    }

    function imagen(item, alto) {
        var a = servidores.getApiClient(item.ServerId);
        var id = item.PrimaryImageItemId || item.Id;
        var marca = item.PrimaryImageTag || (item.ImageTags && item.ImageTags.Primary);
        return a && marca ? a.getScaledImageUrl(id, { type: 'Primary', tag: marca, maxHeight: alto }) : '';
    }

    function pintarTiempo() {
        if (!mando || !estado) return;
        var q = mando.partes;
        var dura = estado.NowPlayingItem.RunTimeTicks;
        q.barra.disabled = !dura || (estado.PlayState || {}).CanSeek === false;
        var s = saltableAhora();
        q.saltar.hidden = !s;
        if (s) q.saltar.querySelector('.vidazmo-texto').textContent = pasaAlSiguiente(s) ? 'Siguiente capítulo' : NOMBRES[s.Type];
        if (q.arrastra) return;
        var va = posicion();
        q.va.textContent = reloj(va);
        q.queda.textContent = dura ? '-' + reloj(dura - va) : '';
        q.barra.value = dura ? va / dura * 1000 : 0;
        q.barra.setAttribute('aria-valuetext', reloj(va));
        q.barra.style.setProperty('--lleno', (dura ? va / dura * 100 : 0) + '%');
    }

    function pintarVolumen() {
        if (!mando || Date.now() - (mando.partes.volumen || 0) < 1500) return;
        var q = mando.partes;
        var v = volumen();
        q.nivel.value = v.nivel;
        q.nivel.style.setProperty('--lleno', v.nivel + '%');
        q.mudo.firstChild.className = 'material-icons ' + (v.mudo || !v.nivel ? 'volume_off' : 'volume_up');
    }

    function pintarMando() {
        if (!mando || !estado) return;
        var q = mando.partes;
        var item = estado.NowPlayingItem;
        var t = titulos(item);
        q.tele.textContent = 'Enviando a ' + nombreTele();
        q.titulo.textContent = t[0];
        q.detalle.textContent = t[1];
        var url = imagen(item, 900);
        if (q.url !== url) {
            q.url = url;
            q.imagen.hidden = !url;
            if (url) q.imagen.src = url;
            q.fondo.style.backgroundImage = url ? 'url("' + url + '")' : '';
        }
        var pausado = !!(estado.PlayState || {}).IsPaused;
        q.pausa.firstChild.className = 'material-icons ' + (pausado ? 'play_arrow' : 'pause');
        q.pausa.setAttribute('aria-label', pausado ? 'Reproducir' : 'Pausa');
        var serie = item.Type === 'Episode' || item.MediaType === 'Audio';
        q.anterior.hidden = !serie;
        q.siguiente.hidden = !serie;
        q.siguiente.disabled = esCast() && !estado.NextMediaType;
        q.audio.hidden = pistas('Audio').length < 2;
        q.subtitulos.hidden = !pistas('Subtitle').length;
        q.calidad.hidden = !esCast() || item.MediaType !== 'Video';
        pintarTiempo();
        pintarVolumen();
    }

    /* Al volver a la app puede que aún no haya llegado ningún aviso de la tele: se mira lo último que sabe la web */
    function hayMando() {
        alCambiarReproductor();
        if (actual && !estado && actual.getPlayerState) anotar(actual.getPlayerState());
        return !!(actual && estado);
    }

    /* ---- Arranque ---- */
    function iniciar(d) {
        if (iniciado || !d || !d.playbackManager) return;
        iniciado = true;
        pm = d.playbackManager;
        window.vidazmoReproductor = pm; // para la portada de inicio.js
        eventos = d.events;
        rutas = d.appRouter;
        servidores = d.ServerConnections || servidores;
        engancharApp();
        engancharReproducir();

        eventos.on(pm, 'pairing', function () {
            conectando();
            // Jellyfin pone un círculo en medio de la pantalla; ya lo dice el aviso de abajo
            setTimeout(function () { d.loading.hide(); }, 0);
        });
        eventos.on(pm, 'paired', function () {
            var c = conexion;
            if (!c) return;
            if (c.ruta) ultimaRuta = c.ruta;
            var local = pm.getCurrentPlayer();
            if (c.destino && local && local.isLocalPlayer) {
                // Sin esto, Jellyfin haría además su propio traspaso
                pm.endPlayerUpdates(local);
                pm._currentPlayer = null;
            }
            var s = sesionCast();
            if (c.destino && s && s.receiver && s.receiver.friendlyName) c.destino.deviceName = s.receiver.friendlyName;
            // La web cambia de reproductor justo después de este aviso
            setTimeout(function () { avisoConectado(c); c.fin(true); }, 0);
        });
        eventos.on(pm, 'pairerror', function () { fallo(); });
        eventos.on(pm, 'playerchange', alCambiarReproductor);
        alCambiarReproductor();

        function avisoConectado(c) {
            if (c.silencio || c.buscando || pendiente || estado || tituloAbriendo) return;
            avisar('Conectado a ' + nombreTele() + '. Elige qué ver', { dura: 6000 });
        }

        // La barra de abajo y el menú llaman a esto para abrir el mando
        var grande = rutas.showNowPlaying;
        rutas.showNowPlaying = function () {
            if (hayMando()) return abrirMando();
            return grande.apply(rutas, arguments);
        };

        // Si algo abre la pantalla de cola de Jellyfin mientras se envía a una tele, se cambia por el mando
        window.addEventListener('hashchange', sinRomper(function () {
            if (!/^#\/?queue/.test(location.hash) || !hayMando()) return;
            history.back();
            setTimeout(abrirMando, 300);
        }));

        window.addEventListener('click', function (e) {
            var b = e.target.closest && e.target.closest('button[aria-controls="app-remote-play-menu"], button[aria-controls="app-remote-play-active-menu"], .headerCastButton');
            if (!b) return;
            e.preventDefault();
            e.stopImmediatePropagation();
            if (actual) menuConectada(); else if (!conexion) elegirTele();
        }, true);

        document.addEventListener('visibilitychange', function () {
            if (document.visibilityState === 'visible' && esCast() && cast.vidazmoPreguntar) cast.vidazmoPreguntar();
        });

        // "Marcar como predeterminado" de Jellyfin solo abría la lista de teles al entrar
        if (localStorage.getItem('autocastPlayerId') === 'Google Cast') localStorage.removeItem('autocastPlayerId');
        conectarSola();
    }

    document.addEventListener('chromecastloaded', sinRomper(function (e) {
        cast = e.detail.player;
        arreglarSaludo(cast);
    }));

    function Mando(d) {
        this.name = 'Vidazmo';
        this.type = 'vidazmo';
        this.id = 'vidazmo-mando';
        sinRomper(iniciar)(d);
    }

    window.vidazmoMando = function () { return Promise.resolve(Mando); };

    /* Si config.json no llega, la web usa una lista suya en la que no está el mando. La app añade otra lista
       (NativeShell.getPlugins) que no depende de la conexión: se pone también ahí. Cargarlo dos veces no hace nada */
    function anadirALaApp(app) {
        if (!app || !app.getPlugins || app.vidazmoMando) return;
        var antes = app.getPlugins;
        app.vidazmoMando = true;
        app.getPlugins = function () {
            var lista = antes.apply(this, arguments) || [];
            return lista.indexOf('vidazmoMando') < 0 ? lista.concat('vidazmoMando') : lista;
        };
    }
    sinRomper(function () {
        var app = window.NativeShell;
        anadirALaApp(app);
        // La app lo define después de esto
        Object.defineProperty(window, 'NativeShell', {
            configurable: true,
            enumerable: true,
            get: function () { return app; },
            set: function (nueva) { app = nueva; sinRomper(anadirALaApp)(nueva); }
        });
    })();
})();
