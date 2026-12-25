/* Botones de Vidazmo en la tele. Va encima del receptor oficial de Jellyfin, sin tocarlo: escucha lo que el móvil le pide y
   lo que él contesta, y cada botón le da la misma orden que daría el móvil. Así los dos ven siempre lo mismo.
   Escrito para navegadores viejos: hay teles que no se actualizan. */
(function () {
    'use strict';
    var CANAL = 'urn:x-cast:com.connectsdk';
    var SEG = 10000000;
    var AUTOMATICA = 99999999; // los mismos valores que mando.js
    var ORIGINAL = 100000000;
    var CALIDADES = [20, 10, 6, 4, 2.5, 1.5, 0.7];
    var SALTOS = { Intro: 'Saltar intro', Outro: 'Saltar créditos', Recap: 'Saltar resumen', Preview: 'Saltar avance', Commercial: 'Saltar anuncios' };
    var TECLAS = { 38: 'arriba', 40: 'abajo', 37: 'izquierda', 39: 'derecha', 13: 'ok', 23: 'ok', 10009: 'volver', 461: 'volver', 27: 'volver', 8: 'volver', 166: 'volver' };
    var NOMBRES = { ArrowUp: 'arriba', ArrowDown: 'abajo', ArrowLeft: 'izquierda', ArrowRight: 'derecha', Enter: 'ok', Select: 'ok', GoBack: 'volver', BrowserBack: 'volver', Escape: 'volver', Backspace: 'volver' };
    var DIBUJOS = {
        atras: 'M12 5V1L7 6l5 5V7a6 6 0 1 1-6 6H4a8 8 0 1 0 8-8z', adelante: 'M12 5V1l5 5-5 5V7a6 6 0 1 0 6 6h2a8 8 0 1 1-8-8z',
        pausa: 'M6 5h4v14H6zM14 5h4v14h-4z', seguir: 'M8 5v14l11-7z', siguiente: 'M6 18l8.5-6L6 6zM16 6v12h2V6z',
        audio: 'M3 9v6h4l5 5V4L7 9zM16.5 12A4.5 4.5 0 0 0 14 8v8a4.5 4.5 0 0 0 2.5-4zM14 3.2v2.1a7 7 0 0 1 0 13.4v2.1a9 9 0 0 0 0-17.6z',
        subs: 'M20 4H4a2 2 0 0 0-2 2v12c0 1.1.9 2 2 2h16a2 2 0 0 0 2-2V6a2 2 0 0 0-2-2zM4 12h4v2H4zm10 6H4v-2h10zm6 0h-4v-2h4zm0-4H10v-2h10z',
        calidad: 'M3 17v2h6v-2zM3 5v2h10V5zm10 16v-2h8v-2h-8v-2h-2v6zM7 9v2H3v2h4v2h2V9zm14 4v-2H11v2zm-6-4h2V7h4V5h-4V3h-2z'
    };
    var ctx, jugador, atender;
    var ultimo = null; // lo último que mandó el móvil: con eso se dan las órdenes desde aquí
    var estado = null;
    var desfase = 0; // en algunos vídeos convertidos, el reloj del reproductor no empieza en cero
    var saludando = false;
    var calidad = null; // null: lo que mida la tele. 0: automática. Si no, el máximo elegido
    var elegidaAqui = false;
    var delMovil = 0;
    var cola = {}; // cambios pedidos mientras se carga otro: solo cuenta el último de cada clase
    var ocupado = 0, relojCola = 0;
    var enCurso = null, intentos = 0; // el cambio que se está haciendo, por si falla la conexión
    var audioPedido = null; // el último audio pedido, aunque aún no haya llegado
    var deNuevo = false;
    var saltables = { id: '', trozos: [] };
    var visto = null; // el trozo que ya se ha ofrecido saltar
    var buscando = null; // adónde se quiere ir mientras se mueve la barra
    var salto = null; // { a, desde }: ya pedido, a la espera de que llegue
    var foco = 'pausa', ultimoBoton = 'pausa', menu = null;
    var nodos = {}, raiz, relojOcultar = 0, relojBuscar = 0, relojSaltar = 0, relojParar = 0, seguidas = 0, ultimaTecla = 0;
    var BOTONES = ['atras', 'pausa', 'adelante', 'audio', 'subs', 'calidad', 'siguiente'];

    function sinRomper(f) {
        return function () { try { return f.apply(this, arguments); } catch (e) { console.warn('Vidazmo', e); } };
    }

    /* ---- Escuchar al receptor oficial ---- */
    function enganchar() {
        ctx = cast.framework.CastReceiverContext.getInstance();
        jugador = ctx.getPlayerManager();

        var oir = ctx.addCustomMessageListener;
        ctx.addCustomMessageListener = function (canal, f) {
            if (canal !== CANAL) return oir.apply(ctx, arguments);
            atender = f;
            return oir.call(ctx, canal, function (e) {
                var m = e.data;
                try {
                    if (typeof m === 'string') m = JSON.parse(m);
                    e = { data: m, senderId: e.senderId, type: e.type };
                    if (delMando(m, e.senderId)) return;
                } catch (x) { console.warn('Vidazmo', x); }
                pasar(e);
            });
        };

        var contar = ctx.sendCustomMessage;
        ctx.sendCustomMessage = function (canal, quien, m) {
            if (canal === CANAL && m) {
                try {
                    if (reintentar(m)) return;
                    // Al saludo contesta «parado» aunque siga reproduciendo, y al móvil se le escondía el mando
                    if (saludando && m.type === 'playbackstop') m.type = 'playbackprogress';
                    if (m.data && m.data.NowPlayingItem) m.data.VidazmoCalidad = calidad;
                    anotar(m);
                } catch (x) { console.warn('Vidazmo', x); }
            }
            return contar.apply(ctx, arguments);
        };

        var empezar = ctx.start;
        ctx.start = function (o) {
            try {
                // Sin esto, en algunos aparatos no llega ninguna tecla
                o.uiConfig = o.uiConfig || new cast.framework.ui.UiConfig();
                o.uiConfig.touchScreenOptimizedApp = true;
            } catch (x) { console.warn('Vidazmo', x); }
            return empezar.call(ctx, o);
        };

        // El receptor manda la posición con decimales una de cada pocas veces («325607060.00000006») y el servidor la rechaza
        var enviar = XMLHttpRequest.prototype.send;
        XMLHttpRequest.prototype.send = function (cuerpo) {
            if (typeof cuerpo === 'string') cuerpo = cuerpo.replace(/("StartTimeTicks":)(\d+\.\d+)/, function (x, a, n) { return a + Math.round(n); });
            return enviar.call(this, cuerpo);
        };

        var E = cast.framework.events.EventType;
        jugador.addEventListener(E.PLAYER_LOADING, sinRomper(function () { ocupar(CARGA); }));
        jugador.addEventListener(E.PLAYER_LOAD_COMPLETE, sinRomper(function () {
            // Otro vídeo, aunque sea el mismo de antes: se empieza de cero
            if (deNuevo) estado = null;
            deNuevo = false;
            enCurso = null;
            intentos = 0;
            ocupar(100);
        }));
        jugador.addEventListener([E.PAUSE, E.PLAYING], sinRomper(function () { if (estado && !salto) mostrar(); pintar(); }));
    }

    /* ---- De uno en uno ----
       El receptor se lía si se le pide otro audio, calidad o salto antes de acabar de cargar el anterior: se queda parado o
       sin atender más cambios. Lo que llegue entretanto espera aquí. */
    var CARGA = 15000;
    var ESPERAN = { Seek: 1, SetAudioStreamIndex: 1, SetSubtitleStreamIndex: 1 };

    function ocupar(ms) {
        ocupado = Date.now() + ms;
        clearTimeout(relojCola);
        relojCola = setTimeout(sinRomper(soltar), ms);
    }

    function soltar() {
        ocupado = 0;
        for (var c in ESPERAN) {
            var e = cola[c];
            if (!e) continue;
            delete cola[c];
            pasar(e);
            if (ocupado) return;
        }
    }

    /* Si se pierde la petición de un cambio, el receptor se rinde y deja de contar por dónde va. Se prueba dos veces más */
    function reintentar(m) {
        if (!enCurso || (m.type !== 'connectionerror' && m.type !== 'playbackerror')) return false;
        if (m.type === 'connectionerror') {
            if (intentos >= 2) { enCurso = null; return false; }
            intentos++;
            // Si entretanto se ha pedido otra cosa, manda eso
            var c = enCurso.data.command;
            if (!cola[c]) cola[c] = enCurso;
            ocupar(700 * intentos);
        }
        return m.type === 'connectionerror' || (Date.now() < ocupado && !!cola[enCurso.data.command]);
    }

    function pasar(e) {
        var c = e.data && e.data.command;
        var o = (e.data && e.data.options) || {};
        if (c === 'SetAudioStreamIndex' && estado) audioPedido = { i: o.index, de: estado.NowPlayingItem.Id };
        if (ESPERAN[c]) {
            if (Date.now() < ocupado) { cola[c] = e; return; }
            enCurso = e;
            // Los subtítulos y los saltos casi nunca vuelven a cargar; si lo hacen, se sabe enseguida
            ocupar(c === 'SetAudioStreamIndex' ? CARGA : 400);
        } else if (/^(PlayNow|Stop|NextTrack|PreviousTrack|Shuffle|InstantMix)$/.test(c)) {
            cola = {};
            enCurso = audioPedido = null;
            intentos = 0;
            deNuevo = c !== 'Stop';
            ocupar(c === 'Stop' ? 0 : CARGA);
        }
        saludando = c === 'Identify';
        try { return atender(e); } finally { saludando = false; }
    }

    /* Lo que llega del móvil. Verdadero si ya está atendido */
    function delMando(m, quien) {
        if (!m || !m.command || !m.serverAddress || !m.accessToken) return false;
        ultimo = { serverAddress: m.serverAddress, accessToken: m.accessToken, userId: m.userId, serverId: m.serverId, receiverName: m.receiverName, senderId: quien };
        if (m.command === 'SetMaxStreamingBitrate') {
            var n = Number(m.options && (m.options.bitrate || m.options.MaxStreamingBitrate)) || 0;
            if (estado) ponerCalidad(n);
            return true;
        }
        if (m.maxBitrate) {
            // El móvil repite su calidad en cada orden: si aquí se ha elegido otra después, manda la de aquí
            if (elegidaAqui && m.maxBitrate === delMovil) m.maxBitrate = window.MaxBitrate;
            else {
                delMovil = m.maxBitrate;
                elegidaAqui = false;
                calidad = m.maxBitrate === AUTOMATICA ? 0 : m.maxBitrate;
            }
        }
        if (/^(Pause|Unpause|PlayPause|Seek|SetAudioStreamIndex|SetSubtitleStreamIndex)$/.test(m.command)) mostrar();
        if (m.command === 'Seek' && m.options) salto = { a: m.options.position * SEG, desde: Date.now() };
        return false;
    }

    function orden(comando, opciones) {
        if (!atender || !ultimo) return;
        pasar({
            senderId: ultimo.senderId,
            data: { command: comando, options: opciones || {}, serverAddress: ultimo.serverAddress, accessToken: ultimo.accessToken, userId: ultimo.userId, serverId: ultimo.serverId, receiverName: ultimo.receiverName }
        });
    }

    /* Lo que el receptor le cuenta al móvil: de ahí sale todo lo que se pinta */
    function anotar(m) {
        if (m.type === 'playbackstop') {
            // Si lo dice en mitad de una carga, puede que siga: no se quita nada hasta estar seguros
            clearTimeout(relojParar);
            relojParar = setTimeout(sinRomper(function () {
                estado = null;
                salto = buscando = visto = null;
                cerrarMenu();
                ocultar();
            }), Date.now() < ocupado ? 2500 : 0);
            return;
        }
        // No ha podido cargar: que no se queden esperando los demás cambios
        if (m.type === 'playbackerror' && ocupado) ocupar(100);
        var d = m.data;
        if (!d || !d.NowPlayingItem || !d.NowPlayingItem.Name) return;
        clearTimeout(relojParar);
        var nuevo = !estado || estado.NowPlayingItem.Id !== d.NowPlayingItem.Id;
        // Mientras cambia de audio o de calidad puede contar que no hay pistas: valen las que ya se sabían
        if (!nuevo && !(d.NowPlayingItem.MediaStreams || []).length) d.NowPlayingItem.MediaStreams = estado.NowPlayingItem.MediaStreams;
        estado = d;
        var p = d.PlayState || {};
        if (p.PositionTicks != null) desfase = p.PositionTicks - jugador.getCurrentTimeSec() * SEG;
        if (nuevo) {
            vestir();
            salto = buscando = visto = null;
            cerrarMenu();
            ir('pausa');
            buscarSaltables(d.NowPlayingItem);
            mostrar();
        }
        pintar();
    }

    function esVideo() { return estado.NowPlayingItem.MediaType === 'Video'; }
    function dura() { return (estado && estado.NowPlayingItem.RunTimeTicks) || 0; }
    function enPausa() { return jugador.getPlayerState() === 'PAUSED'; }

    function posicion() {
        var t = Math.max(0, jugador.getCurrentTimeSec() * SEG + desfase);
        // Recién pedido un salto, el reproductor aún cuenta por donde iba
        if (salto) {
            if (Date.now() - salto.desde > 15000 || (Date.now() - salto.desde > 400 && Math.abs(t - salto.a) < 4 * SEG)) salto = null;
            else return salto.a;
        }
        return dura() ? Math.min(t, dura()) : t;
    }

    /* ---- Moverse por el vídeo ---- */
    function saltarA(t) {
        clearTimeout(relojBuscar);
        buscando = null;
        seguidas = 0;
        if (!estado) return;
        if (dura()) t = Math.min(t, dura() - 5 * SEG);
        t = Math.max(0, Math.round(t));
        salto = { a: t, desde: Date.now() };
        orden('Seek', { position: t / SEG });
        pintar();
    }

    /* Varias pulsaciones seguidas son un solo salto, y manteniendo la tecla va cada vez más deprisa */
    function buscar(segundos) {
        if (!estado || (estado.PlayState || {}).CanSeek === false) return;
        seguidas++;
        var paso = segundos * (seguidas > 30 ? 12 : seguidas > 15 ? 6 : seguidas > 6 ? 3 : 1);
        var t = (buscando == null ? posicion() : buscando) + paso * SEG;
        buscando = Math.max(0, dura() ? Math.min(t, dura() - 5 * SEG) : t);
        clearTimeout(relojBuscar);
        relojBuscar = setTimeout(sinRomper(function () { saltarA(buscando); }), 700);
        pintar();
    }

    /* ---- Intro y créditos ---- */
    function buscarSaltables(item) {
        var estos = saltables = { id: item.Id, trozos: [] };
        if (item.MediaType !== 'Video' || !ultimo) return;
        var x = new XMLHttpRequest();
        x.open('GET', ultimo.serverAddress.replace(/\/+$/, '') + '/MediaSegments/' + item.Id);
        x.setRequestHeader('Authorization', 'MediaBrowser Token="' + ultimo.accessToken + '"');
        x.onload = sinRomper(function () {
            if (x.status !== 200) return;
            estos.trozos = (JSON.parse(x.responseText).Items || []).filter(function (s) { return SALTOS[s.Type] && s.EndTicks - s.StartTicks > 3 * SEG; });
        });
        x.send();
    }

    function saltable() {
        if (!estado || estado.NowPlayingItem.Id !== saltables.id) return null;
        var va = buscando == null ? posicion() : buscando;
        return saltables.trozos.filter(function (s) { return va >= s.StartTicks && va < s.EndTicks - 2 * SEG; })[0] || null;
    }

    /* Unos créditos que llegan hasta el final, con otro capítulo detrás: se pasa a ese */
    function alSiguiente(s) { return s.Type === 'Outro' && !!estado.NextMediaType && !!dura() && s.EndTicks > dura() - 15 * SEG; }

    function saltarTrozo() {
        var s = saltable();
        if (!s) return;
        if (alSiguiente(s)) orden('NextTrack'); else saltarA(s.EndTicks);
        ir('pausa');
    }

    /* ---- Audio, subtítulos y calidad ---- */
    function pistas(tipo) {
        return ((estado && estado.NowPlayingItem.MediaStreams) || []).filter(function (s) { return s.Type === tipo; });
    }

    function nombrePista(s) {
        var nombre = '';
        try {
            if (s.Language && s.Language !== 'und') nombre = new Intl.DisplayNames(['es'], { type: 'language', fallback: 'none' }).of(s.Language) || '';
        } catch (e) { /* tele vieja o idioma mal escrito */ }
        if (!nombre) nombre = { spa: 'Español', eng: 'Inglés', jpn: 'Japonés', fre: 'Francés', fra: 'Francés', ger: 'Alemán', deu: 'Alemán', ita: 'Italiano', por: 'Portugués', cat: 'Catalán', glg: 'Gallego', baq: 'Euskera', eus: 'Euskera' }[s.Language] || '';
        if (!nombre) return [s.DisplayTitle || 'Pista ' + s.Index, ''];
        var mas = [s.Title, s.IsForced && 'solo lo imprescindible', s.IsHearingImpaired && 'para sordos', s.ChannelLayout];
        return [nombre.charAt(0).toUpperCase() + nombre.slice(1), mas.filter(Boolean).join(' · ')];
    }

    function mbps(n) { return String(Math.round(n / 100000) / 10).replace('.', ',') + ' Mb/s'; }

    function ponerCalidad(n) {
        calidad = n;
        elegidaAqui = true;
        window.MaxBitrate = n || AUTOMATICA;
        salto = { a: posicion(), desde: Date.now() };
        // Pedirle el audio que ya tiene vuelve a abrir el vídeo por donde iba, con la calidad nueva
        var id = estado.NowPlayingItem.Id;
        orden('SetAudioStreamIndex', { index: audioPedido && audioPedido.de === id ? audioPedido.i : (estado.PlayState || {}).AudioStreamIndex });
    }

    function abrirMenu(cual) {
        var p = estado.PlayState || {};
        var o = [];
        if (cual === 'calidad') {
            var video = pistas('Video')[0] || {};
            o.push(['Automática', 0, 'Baja y sube sola según la conexión'], ['Original', ORIGINAL, (video.BitRate ? mbps(video.BitRate) + ' · ' : '') + 'No baja aunque se pare']);
            CALIDADES.forEach(function (c) {
                var n = Math.round(c * 1000000);
                if (!video.BitRate || n < video.BitRate * 0.95) o.push(['Hasta ' + mbps(n), n, '']);
            });
        } else {
            if (cual === 'subs') o.push(['Sin subtítulos', -1, '']);
            pistas(cual === 'audio' ? 'Audio' : 'Subtitle').forEach(function (s) { var n = nombrePista(s); o.push([n[0], s.Index, n[1]]); });
        }
        var puesta = cual === 'calidad' ? calidad || 0 : cual === 'audio' ? p.AudioStreamIndex : p.SubtitleStreamIndex == null ? -1 : p.SubtitleStreamIndex;
        var i = 0;
        o.forEach(function (x, n) { if (x[1] === puesta) i = n; });
        menu = { cual: cual, opciones: o, puesta: puesta, i: i };
        pintarMenu();
        mostrar();
    }

    function elegir() {
        var m = menu;
        var valor = m.opciones[m.i][1];
        cerrarMenu();
        if (valor === m.puesta) return mostrar();
        if (m.cual === 'calidad') ponerCalidad(valor);
        else {
            if (m.cual === 'audio') salto = { a: posicion(), desde: Date.now() };
            orden(m.cual === 'audio' ? 'SetAudioStreamIndex' : 'SetSubtitleStreamIndex', { index: valor });
        }
        mostrar();
    }

    function cerrarMenu() { menu = null; if (raiz) pintarMenu(); }

    function pintarMenu() {
        raiz.classList.toggle('menu', !!menu);
        nodos.menu.textContent = '';
        if (!menu) return pintar();
        el('h2', '', nodos.menu, { audio: 'Audio', subs: 'Subtítulos', calidad: 'Calidad' }[menu.cual]);
        // Si hay muchas, se ven siempre las de alrededor de la elegida
        var CABEN = 7;
        var desde = Math.max(0, Math.min(menu.i - 3, menu.opciones.length - CABEN));
        menu.opciones.slice(desde, desde + CABEN).forEach(function (o, n) {
            var i = desde + n;
            var f = el('div', 'vt-op' + (i === menu.i ? ' foco' : '') + (o[1] === menu.puesta ? ' puesta' : ''), nodos.menu, o[0]);
            if (o[2]) el('small', '', f, o[2]);
            f.onclick = sinRomper(function () { if (menu && !repetido()) { menu.i = i; elegir(); } });
        });
        pintar();
    }

    /* ---- Pintar ---- */
    function el(tipo, clase, padre, texto, id) {
        var e = document.createElement(tipo);
        if (clase) e.className = clase;
        if (texto) e.textContent = texto;
        if (id) { e.id = 'vt-' + id; nodos[id] = e; }
        padre.appendChild(e);
        return e;
    }

    function dibujo(b, nombre) {
        if (b.dibujo === nombre) return;
        b.dibujo = nombre;
        b.querySelector('path').setAttribute('d', DIBUJOS[nombre]);
    }

    function boton(id, texto, padre) {
        var b = el('div', 'vt-b', padre, '', id);
        b.innerHTML = '<svg viewBox="0 0 24 24"><path/></svg><span></span>';
        b.querySelector('span').textContent = texto;
        dibujo(b, id);
        return b;
    }

    function montar() {
        raiz = el('div', '', document.body);
        raiz.id = 'vt';
        var capa = el('div', '', raiz, '', 'capa');
        var arriba = el('div', '', capa, '', 'arriba');
        el('div', '', arriba, '', 'titulo');
        el('div', '', arriba, '', 'detalle');
        var abajo = el('div', '', capa, '', 'abajo');
        var barra = el('div', '', abajo, '', 'barra');
        el('div', '', el('div', '', barra, '', 'riel'), '', 'lleno');
        el('div', '', barra, '', 'bola');
        var tiempos = el('div', '', abajo, '', 'tiempos');
        el('span', '', tiempos, '', 'va');
        el('span', '', tiempos, '', 'queda');
        var fila = el('div', '', abajo, '', 'botones');
        var textos = { atras: '10', pausa: 'Pausa', adelante: '10', audio: 'Audio', subs: 'Subtítulos', calidad: 'Calidad', siguiente: 'Siguiente' };
        BOTONES.forEach(function (n) { boton(n, textos[n], fila); });
        el('div', '', capa, '', 'menu');
        el('div', 'vt-b', raiz, '', 'saltar');

        // Mandos que mueven una flecha, como un ratón
        BOTONES.concat('saltar').forEach(function (n) {
            nodos[n].addEventListener('click', sinRomper(function () { if (repetido()) return; if (menu) cerrarMenu(); ir(n); pulsar(n); mostrar(); }));
            nodos[n].addEventListener('mouseover', sinRomper(function () { if (!menu && !repetido()) ir(n); }));
        });
        barra.addEventListener('click', sinRomper(function (e) {
            if (repetido()) return;
            var r = nodos.riel.getBoundingClientRect();
            ir('barra');
            saltarA((e.clientX - r.left) / r.width * dura());
            mostrar();
        }));
        document.addEventListener('mousemove', sinRomper(function () { if (estado) mostrar(); }));
        setInterval(sinRomper(function () { if (estado) { ofrecer(); pintar(); acomodar(); } }), 500);
    }

    /* Dentro de la pieza de Google: fuera sus botones, que saldrían debajo de los nuestros, y los subtítulos suben al enseñarlos */
    function vestir() {
        var c = document.querySelector('cast-media-player');
        if (!c || !c.shadowRoot || c.shadowRoot.querySelector('#vt-estilo')) return;
        var s = document.createElement('style');
        s.id = 'vt-estilo';
        s.textContent = 'tv-overlay{display:none!important}.shaka-text-container{transition:bottom .2s}:host(.vt-arriba) .shaka-text-container{bottom:24%!important;height:auto!important}';
        c.shadowRoot.appendChild(s);
    }

    /* Según la tele, los subtítulos los pinta Shaka (el estilo de arriba) o el propio navegador: a esos se les cambia la línea */
    var subidos = [];
    function acomodar() {
        var c = document.querySelector('cast-media-player');
        var v = c && c.shadowRoot && c.shadowRoot.querySelector('video');
        if (!v) return;
        if (!visible()) {
            subidos.forEach(function (x) { x.line = 'auto'; });
            subidos = [];
            return;
        }
        [].forEach.call(v.textTracks, function (p) {
            if (p.mode !== 'showing') return;
            [].forEach.call(p.activeCues || [], function (x) {
                if (x.line === 'auto') { x.line = -6; subidos.push(x); }
            });
        });
    }

    // Algunos mandos mandan la tecla y además un clic: solo cuenta una
    function repetido() { return Date.now() - ultimaTecla < 400; }

    function reloj(t) {
        var s = Math.max(0, Math.floor(t / SEG));
        var h = Math.floor(s / 3600), m = Math.floor(s / 60) % 60;
        function dos(n) { return (n < 10 ? '0' : '') + n; }
        return (h ? h + ':' + dos(m) : m) + ':' + dos(s % 60);
    }

    function hay(n) {
        if (!estado) return false;
        if (n === 'audio') return esVideo() && pistas('Audio').length > 1;
        if (n === 'subs') return esVideo() && pistas('Subtitle').length > 0;
        if (n === 'calidad') return esVideo();
        if (n === 'siguiente') return !!estado.NextMediaType;
        if (n === 'saltar') return !!saltable() && (visible() || Date.now() < relojSaltar);
        return true;
    }

    function poner(nodo, texto) { if (nodo.textContent !== texto) nodo.textContent = texto; }

    function pintar() {
        if (!raiz || !estado) return;
        var i = estado.NowPlayingItem;
        var serie = i.Type === 'Episode';
        var n = serie && i.ParentIndexNumber != null && i.IndexNumber != null ? 'T' + i.ParentIndexNumber + ':E' + i.IndexNumber + ' · ' : '';
        poner(nodos.titulo, (serie && i.SeriesName) || i.Name || '');
        poner(nodos.detalle, serie ? n + (i.Name || '') : i.Artists && i.Artists.length ? i.Artists.join(', ') : String(i.ProductionYear || ''));
        var va = buscando == null ? posicion() : buscando;
        var p = dura() ? Math.min(100, va / dura() * 100) + '%' : '0%';
        nodos.lleno.style.width = p;
        nodos.bola.style.left = p;
        poner(nodos.va, reloj(va));
        poner(nodos.queda, dura() ? '-' + reloj(dura() - va) : '');
        nodos.tiempos.className = buscando == null ? '' : 'buscando';
        dibujo(nodos.pausa, enPausa() ? 'seguir' : 'pausa');
        poner(nodos.pausa.querySelector('span'), enPausa() ? 'Seguir' : 'Pausa');
        var s = saltable();
        if (s) poner(nodos.saltar, alSiguiente(s) ? 'Siguiente capítulo' : SALTOS[s.Type]);
        if (!hay(foco)) foco = hay(ultimoBoton) ? ultimoBoton : 'pausa';
        BOTONES.concat('saltar').forEach(function (b) {
            nodos[b].style.display = hay(b) ? 'inline-block' : 'none';
            nodos[b].classList.toggle('foco', !menu && foco === b);
        });
        nodos.barra.classList.toggle('foco', !menu && foco === 'barra');
    }

    function visible() { return raiz.classList.contains('visible'); }

    function mostrar() {
        if (!raiz || !estado) return;
        raiz.classList.add('visible');
        document.querySelector('cast-media-player').classList.add('vt-arriba');
        acomodar();
        clearTimeout(relojOcultar);
        relojOcultar = setTimeout(sinRomper(function () {
            // En pausa o eligiendo algo se quedan puestos
            if (menu || buscando != null || enPausa()) mostrar(); else ocultar();
        }), 5000);
    }

    function ocultar() {
        if (!raiz) return;
        clearTimeout(relojOcultar);
        raiz.classList.remove('visible');
        document.querySelector('cast-media-player').classList.remove('vt-arriba');
        acomodar();
        if (!estado) nodos.saltar.style.display = 'none';
        else pintar();
    }

    /* Al empezar la intro sale solo ese botón, ya elegido: basta con darle a OK */
    function ofrecer() {
        var s = saltable();
        if (s === visto) return;
        visto = s;
        relojSaltar = s ? Date.now() + 10000 : 0;
        if (!s) return;
        if (!visible() && !menu) foco = 'saltar';
    }

    /* ---- Mando de la tele ---- */
    function ir(n) { foco = n; if (BOTONES.indexOf(n) >= 0) ultimoBoton = n; pintar(); }

    function pulsar(n) {
        if (n === 'pausa') { if (enPausa()) jugador.play(); else jugador.pause(); }
        else if (n === 'atras') buscar(-10);
        else if (n === 'adelante') buscar(10);
        else if (n === 'saltar') saltarTrozo();
        else if (n === 'siguiente') orden('NextTrack');
        else if (n === 'barra') { if (buscando != null) saltarA(buscando); else pulsar('pausa'); }
        else abrirMenu(n);
    }

    function mover(d) {
        if (menu) {
            if (d === 'arriba') menu.i = Math.max(0, menu.i - 1);
            if (d === 'abajo') menu.i = Math.min(menu.opciones.length - 1, menu.i + 1);
            return pintarMenu();
        }
        var fila = BOTONES.filter(hay);
        var i = fila.indexOf(foco);
        if (foco === 'barra') {
            if (d === 'izquierda') buscar(-10);
            else if (d === 'derecha') buscar(10);
            else if (d === 'abajo') ir(hay(ultimoBoton) ? ultimoBoton : 'pausa');
            else if (hay('saltar')) ir('saltar');
        } else if (foco === 'saltar') { if (d === 'abajo') ir('barra'); }
        else if (d === 'arriba') ir('barra');
        else if (d === 'izquierda' && i > 0) ir(fila[i - 1]);
        else if (d === 'derecha' && i < fila.length - 1) ir(fila[i + 1]);
    }

    function tecla(e) {
        var n = NOMBRES[e.key] || TECLAS[e.keyCode];
        if (!n || !estado || !raiz) return;
        // Sin nada en pantalla, «volver» es para la tele: sale del reproductor
        if (n === 'volver' && !menu && !visible()) return;
        e.preventDefault();
        e.stopImmediatePropagation();
        ultimaTecla = Date.now();
        if (n === 'ok' && e.repeat) return;
        if (n === 'volver') {
            if (buscando != null) { clearTimeout(relojBuscar); buscando = null; seguidas = 0; pintar(); }
            else if (menu) { cerrarMenu(); mostrar(); }
            else ocultar();
            return;
        }
        if (!visible()) {
            // Con los botones escondidos: OK pausa (o salta la intro), y a los lados se mueve por el vídeo
            if (n === 'ok') { if (foco !== 'saltar' || !hay('saltar')) ir('pausa'); pulsar(foco); }
            else if (n === 'izquierda' || n === 'derecha') { ir('barra'); mover(n); }
            else ir('pausa');
            return mostrar();
        }
        if (n === 'ok') { if (menu) elegir(); else pulsar(foco); } else mover(n);
        mostrar();
    }

    // En la ventana y antes que nadie: así llegan aunque los controles de Google se queden con el foco
    window.addEventListener('keydown', sinRomper(tecla), true);
    window.addEventListener('DOMContentLoaded', sinRomper(function () { montar(); window.focus(); }));
    sinRomper(enganchar)();
})();
