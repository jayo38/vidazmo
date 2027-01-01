/* Ajustes, como en un móvil: categorías con su globo de color, nombres que se entienden y un buscador que lleva a la opción.
   Las páginas y lo que guardan son las de Jellyfin; aquí solo se ordenan y se les cambia el nombre. */
(function () {
    'use strict';
    var raiz = document.documentElement;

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

    window.vidazmoGlobo = function (dibujo, color) {
        var g = el('span', 'vidazmo-globo');
        g.style.background = color;
        g.appendChild(icono(dibujo));
        return g;
    };

    /* ---- Categorías ---- */
    // enlace: la entrada de Jellyfin que se pulsa. app: lo que abre nuestra app. Si no está en este aparato, la categoría no sale
    var CATEGORIAS = {
        // Estas tres son trozos de la misma página de Jellyfin, que mezclaba demasiado
        video: { titulo: 'Calidad de imagen', detalle: 'Si se corta o se ve borroso', dibujo: 'high_quality', color: '#d92d3a', enlace: '.lnkPlaybackPreferences', grupo: 0 },
        audio: { titulo: 'Idioma y sonido', detalle: 'En qué idioma se oye, altavoces', dibujo: 'record_voice_over', color: '#1f9d55', enlace: '.lnkPlaybackPreferences', grupo: 0 },
        subtitulos: { titulo: 'Subtítulos', detalle: 'Idioma, tamaño, color y cuándo salen', dibujo: 'closed_caption', color: '#b26a00', enlace: '.lnkSubtitlePreferences', grupo: 0 },
        capitulos: { titulo: 'Capítulos e intros', detalle: 'Saltar intros, siguiente capítulo', dibujo: 'skip_next', color: '#00838f', enlace: '.lnkPlaybackPreferences', grupo: 0 },
        aspecto: { titulo: 'Aspecto', detalle: 'Colores, fondos, idioma de los menús', dibujo: 'palette', color: '#7b3fc4', enlace: '.lnkDisplayPreferences', grupo: 1 },
        inicio: { titulo: 'Pantalla de inicio', detalle: 'Qué filas salen y en qué orden', dibujo: 'home', color: '#1976d2', enlace: '.lnkHomePreferences', grupo: 1 },
        favoritos: { titulo: 'Corazón de favoritos', detalle: 'Que salga en las fichas', dibujo: 'favorite', color: '#c2417c', grupo: 1 },
        app: { titulo: 'La app en este móvil', detalle: 'Reproductor, dirección del servidor, versión', dibujo: 'phone_android', color: '#4a5568', enlace: '.clientSettings', grupo: 2 },
        direcciones: { titulo: 'Direcciones del servidor', detalle: 'En casa, Tailscale y pública', dibujo: 'dns', color: '#1976d2', app: 'direcciones', grupo: 2 },
        descargas: { titulo: 'Ajustes de descargas', detalle: 'Con wifi o datos, y en qué carpeta', dibujo: 'download', color: '#00838f', app: 'ajustesDescargas', grupo: 2 },
        mando: { titulo: 'Mando y teclado', detalle: 'Usar un mando de juegos', dibujo: 'gamepad', color: '#4a5568', enlace: '.lnkControlsPreferences', grupo: 2 },
        conectar: { titulo: 'Conectar otro aparato', detalle: 'Entrar en una tele u ordenador con un código', dibujo: 'phonelink_lock', color: '#c2417c', enlace: '.lnkQuickConnectPreferences', grupo: 2 },
        cuenta: { titulo: 'Mi cuenta', enlace: '.lnkUserProfile' },
        admin: { titulo: 'Administrador', detalle: 'Usuarios, papelera, actualizaciones y servidor', dibujo: 'shield', color: '#c62828' }
    };

    var GRUPOS = ['Al ver algo', 'Cómo se ve Vidazmo', 'Este aparato'];

    /* ---- Opciones: categoría, dónde está, nombre, otras palabras para encontrarla y, con un 1, si es de las raras ----
       Sin nombre, se queda el de Jellyfin. Al final, 'sin': no se le cambia el nombre; 'vidazmo': solo está en nuestra app. */
    var OPCIONES = [
        ['cuenta', '', 'Cambiar mi contraseña', 'clave pin seguridad'],
        ['cuenta', '', 'Cambiar mi foto', 'imagen avatar perfil'],

        ['video', '.selectVideoInternetQuality', 'Fuera de casa', 'calidad video datos internet lento se corta se para cargando pixelado borroso resolucion bitrate mala'],
        ['video', '.selectVideoInNetworkQuality', 'En casa', 'calidad video wifi red local lento se corta se para cargando pixelado borroso resolucion bitrate mala'],
        ['video', '.selectChromecastVideoQuality', 'Al enviar a la tele', 'calidad video chromecast google cast television transmitir se corta'],
        ['audio', '.selectMusicInternetQuality', 'Calidad de la música', 'canciones sonido datos'],
        ['audio', '#selectAudioLanguage', 'Idioma del audio', 'voz voces doblaje español castellano ingles japones version original vose'],
        ['audio', '.chkPlayDefaultAudioTrack', 'Usar la voz que traiga el archivo', 'pista predeterminada voz doblaje'],
        ['audio', '#selectAllowedAudioChannels', 'Altavoces', 'canales de sonido estereo 5.1 7.1 surround no se oye se oye bajo voces bajas volumen'],
        ['capitulos', '.chkEpisodeAutoPlay', 'Poner solo el siguiente capítulo', 'episodio automatico seguido autoplay continuo'],
        ['capitulos', '.chkEnableNextVideoOverlay', 'Avisar del siguiente capítulo al acabar', 'episodio proximo final creditos cuadro'],
        ['capitulos', '.selectStillWatchingOption', 'Preguntar si sigo viendo', 'sigues viendo aviso se para solo dormido'],
        ['capitulos', '#segmentTypeAction__Intro', 'Al llegar a la intro', 'saltar introduccion opening cabecera omitir'],
        ['capitulos', '#segmentTypeAction__Outro', 'Al llegar a los créditos', 'saltar final ending omitir'],
        ['capitulos', '#segmentTypeAction__Recap', 'Al llegar al resumen', 'capitulos anteriores saltar recapitulacion anteriormente omitir'],
        ['capitulos', '#segmentTypeAction__Preview', 'Al llegar al avance', 'proximo capitulo saltar adelanto preview omitir'],
        ['capitulos', '#segmentTypeAction__Commercial', 'Al llegar a los anuncios', 'saltar publicidad omitir'],
        ['capitulos', '.selectSkipForwardLength', 'Cuánto salta el botón de adelantar', 'segundos avanzar avance rapido'],
        ['capitulos', '.selectSkipBackLength', 'Cuánto salta el botón de atrasar', 'segundos retroceder retroceso rebobinar'],
        ['capitulos', '.chkRememberAudioSelections', 'Recordar el audio del capítulo anterior', 'mantener idioma pista voz'],
        ['capitulos', '.chkRememberSubtitleSelections', 'Recordar los subtítulos del capítulo anterior', 'mantener idioma pista'],
        ['capitulos', '.chkEnableCinemaMode', 'Poner tráilers antes de la película', 'modo cine introducciones'],
        ['video', '.chkExternalVideoPlayer', 'Abrir los vídeos en otra app', 'reproductor externo vlc'],
        ['audio', '#selectAudioNormalization', 'Igualar el volumen de las canciones', 'musica normalizacion sube baja', 1],
        ['video', '.selectChromecastVersion', '', 'google cast tele', 1],
        ['video', '.selectMaxVideoWidth', 'Resolución máxima al convertir', 'transcodificacion 1080 720 4k', 1],
        ['video', '.chkLimitSupportedVideoResolution', 'No pasar nunca de esa resolución', 'limitar maxima 4k', 1],
        ['audio', '.chkDisableVbrAudioEncoding', '', 'vbr codificacion', 1],
        ['video', '.chkPreferFmp4HlsContainer', '', 'hls fmp4 hevc av1', 1],
        ['audio', '.chkEnableDts', '', 'sonido receptor barra', 1],
        ['audio', '.chkEnableTrueHd', '', 'sonido receptor barra atmos', 1],
        ['video', '.chkEnableHi10p', '', 'h264 10 bits anime pantalla negra', 1],
        ['video', '.chkLimitSegmentLength', '', 'hls se congela al avanzar', 1],
        ['video', '#selectPreferredTranscodeVideoCodec', '', 'codec transcodificacion', 1],
        ['video', '#selectPreferredTranscodeVideoAudioCodec', '', 'codec transcodificacion sonido', 1],
        ['audio', '.chkAlwaysRemuxFlac', '', 'musica', 1],
        ['audio', '.chkAlwaysRemuxMp3', '', 'musica', 1],

        ['subtitulos', '#selectSubtitleLanguage', 'Idioma de los subtítulos', 'español castellano ingles letras'],
        ['subtitulos', '#selectSubtitlePlaybackMode', 'Cuándo salen', 'subtitulos quitar desactivar poner activar siempre nunca forzados modo no salen letras'],
        ['subtitulos', '#selectTextSize', 'Tamaño de los subtítulos', 'letra grande pequeña no se leen'],
        ['subtitulos', '#inputTextColor', 'Color de los subtítulos', 'letra amarillo blanco'],
        ['subtitulos', '#inputTextBackground', 'Fondo de los subtítulos', 'recuadro caja negro transparente'],
        ['subtitulos', '#selectTextWeight', 'Grosor de la letra', 'negrita subtitulos'],
        ['subtitulos', '#selectFont', 'Tipo de letra', 'fuente subtitulos'],
        ['subtitulos', '#selectDropShadow', 'Sombra o borde de la letra', 'contorno subtitulos no se leen'],
        ['subtitulos', '#sliderVerticalPosition', 'Altura a la que salen los subtítulos', 'posicion arriba abajo'],
        ['subtitulos', '#selectSubtitleStyling', '', 'estilo nativo personalizado', 1],
        ['subtitulos', '#selectSubtitleBurnIn', 'Pegar los subtítulos a la imagen', 'incrustar quemar pgs convertir', 1],
        ['subtitulos', '#chkSubtitleRenderPgs', '', 'pgs vobsub', 1],
        ['subtitulos', '#selectBitmapSubtitleAspectMode', '', 'pgs vobsub', 1],
        ['subtitulos', '#chkAlwaysBurnInSubtitleWhenTranscoding', 'Pegarlos siempre al convertir el vídeo', 'incrustar quemar desincronizados', 1],

        ['aspecto', '#display-settings-language-label', 'Idioma de los menús', 'español ingles aplicacion lengua'],
        ['aspecto', '#display-settings-locale-label', 'Formato de la fecha y la hora', 'dia mes reloj'],
        ['aspecto', '#display-settings-theme-label', 'Tema (colores)', 'oscuro claro negro modo noche'],
        ['aspecto', '#display-settings-layout-label', 'Modo tele, móvil u ordenador', 'diseño visualizacion pantalla grande', 1],
        ['aspecto', '[name="enableLibraryBackdrops"]', 'Imágenes de fondo', 'fondos bibliotecas'],
        ['aspecto', '[name="enableLibraryThemeSongs"]', 'Poner la música de cada serie al entrar en ella', 'cancion banda sonora suena sola'],
        ['aspecto', '[name="enableLibraryThemeVideos"]', 'Poner el vídeo de cada serie al entrar en ella', 'tema fondo'],
        ['aspecto', '[name="enableFasterAnimation"]', 'Animaciones más rápidas', 'lento va lento movimiento'],
        ['aspecto', '[name="displayMissingEpisodes"]', 'Enseñar los capítulos que faltan', 'ausentes episodios temporadas'],
        ['aspecto', '[name="enableItemDetailsBanner"]', 'Imagen grande arriba en cada ficha', 'banner barra de detalles'],
        ['aspecto', '#display-settings-screensaver-label', 'Salvapantallas', 'protector de pantalla'],
        ['aspecto', '[name="maxDaysForNextUp"]', 'Días que aguanta una serie en «Seguir viendo»', 'a continuacion desaparece quitar serie'],
        ['aspecto', '[name="enableRewatchingInNextUp"]', 'Series que vuelves a ver, en «Seguir viendo»', 'a continuacion repetir otra vez'],
        ['aspecto', '[name="episodeImagesInNextUp"]', '', 'miniatura a continuacion', 1],
        ['aspecto', '[name="libraryPageSize"]', 'Cuántas películas salen por página', 'biblioteca tamaño'],
        ['aspecto', '[name="enableBlurHash"]', '', 'cargando imagenes borrosas', 1],
        ['aspecto', '[name="slideshowInterval"]', '', 'fotos presentacion', 1],
        ['aspecto', '[name="screensaverTime"]', '', 'salvapantallas', 1],
        ['aspecto', '[name="backdropScreensaverInterval"]', '', 'salvapantallas', 1],
        ['aspecto', '[name="disableCustomCss"]', '', 'css', 1],
        ['aspecto', '[name="customCss"]', '', 'css', 1],
        ['aspecto', '#display-settings-dashboard-theme-label', '', 'panel colores', 1],

        ['inicio', '#selectHomeSection1', 'Qué filas salen en el inicio y en qué orden', 'secciones seguir viendo a continuacion ultimos ordenar quitar', 0, 'sin'],
        ['inicio', '.chkHidePlayedFromLatest', 'No enseñar en «Reciente» lo que ya he visto', 'esconder ocultar ultimos vistos'],

        ['app', '', 'Dirección del servidor', 'ip url conexion no conecta casa fuera tailscale', 0, 'vidazmo'],
        ['app', '', 'Calidad automática en la app', 'sube baja internet lento se corta se para', 0, 'vidazmo'],
        ['app', '', 'Tamaño y estilo de los subtítulos en la app', 'letra grande pequeña sombra no se leen', 0, 'vidazmo'],
        ['app', '', 'Reproductor de vídeo de la app', 'cambiar exoplayer segundo plano gestos brillo volumen'],
        ['app', '', 'Versión de la app', 'actualizar sola datos moviles wifi'],
        ['mando', '.chkEnableGamepad', 'Usar un mando de juegos', 'gamepad consola'],
        ['mando', '.chkSmoothScroll', 'Desplazamiento suave', 'movimiento'],
        ['descargas', '', 'Descargar con wifi o con datos', 'descargas sin internet moviles red itinerancia'],
        ['descargas', '', 'Carpeta de las descargas', 'guardar espacio memoria tarjeta'],
        ['direcciones', '', 'IP o dominio del servidor', 'direccion ip casa fuera tailscale publica dominio cambiar de servidor conexion'],
        ['conectar', '', 'Entrar en la tele con un código', 'conexion rapida quick connect iniciar sesion ordenador'],

        ['favoritos', '', 'Esconder el corazón de favoritos', 'quitar me gusta boton ficha'],

        ['admin', '', 'Añadir, borrar o cambiar usuarios', 'cuenta crear familia contraseña'],
        ['admin', '', 'Qué bibliotecas ve cada usuario', 'permisos acceso niños'],
        ['admin', '', 'Papelera', 'recuperar restaurar borrado'],
        ['admin', '', 'Buscar películas y series nuevas', 'escanear biblioteca no sale falta actualizar'],
        ['admin', '', 'Comprobar actualizaciones', 'version nueva vidazmo'],
        ['admin', '', 'Reiniciar el servidor', 'no va falla colgado'],
        ['admin', '', 'Calidad automática en la tele y en la app', 'chromecast se corta'],
        ['admin', '', 'Panel de control completo', 'jellyfin complementos registros tareas']
    ];

    /* Un dibujo por opción, para encontrarla de un vistazo */
    var DIBUJOS = {
        '.selectVideoInternetQuality': 'public',
        '.selectVideoInNetworkQuality': 'wifi',
        '.selectChromecastVideoQuality': 'cast',
        '.selectMusicInternetQuality': 'music_note',
        '#selectAudioLanguage': 'language',
        '.chkPlayDefaultAudioTrack': 'audiotrack',
        '#selectAllowedAudioChannels': 'speaker',
        '.chkEpisodeAutoPlay': 'skip_next',
        '.chkEnableNextVideoOverlay': 'notifications',
        '.selectStillWatchingOption': 'help_outline',
        '#segmentTypeAction__Intro': 'fast_forward',
        '#segmentTypeAction__Outro': 'last_page',
        '#segmentTypeAction__Recap': 'replay',
        '#segmentTypeAction__Preview': 'visibility',
        '#segmentTypeAction__Commercial': 'block',
        '.selectSkipForwardLength': 'forward_10',
        '.selectSkipBackLength': 'replay_10',
        '.chkRememberAudioSelections': 'history',
        '.chkRememberSubtitleSelections': 'history',
        '.chkEnableCinemaMode': 'theaters',
        '.chkExternalVideoPlayer': 'open_in_new',
        '#selectSubtitleLanguage': 'language',
        '#selectSubtitlePlaybackMode': 'subtitles',
        '#selectTextSize': 'format_size',
        '#inputTextColor': 'format_color_text',
        '#inputTextBackground': 'format_color_fill',
        '#selectTextWeight': 'format_bold',
        '#selectFont': 'font_download',
        '#selectDropShadow': 'layers',
        '#sliderVerticalPosition': 'swap_vert',
        '#display-settings-language-label': 'translate',
        '#display-settings-locale-label': 'event',
        '#display-settings-theme-label': 'palette',
        '#display-settings-layout-label': 'devices',
        '[name="enableLibraryBackdrops"]': 'wallpaper',
        '[name="enableLibraryThemeSongs"]': 'music_note',
        '[name="enableLibraryThemeVideos"]': 'movie',
        '[name="enableFasterAnimation"]': 'speed',
        '[name="displayMissingEpisodes"]': 'playlist_add',
        '[name="enableItemDetailsBanner"]': 'image',
        '#display-settings-screensaver-label': 'brightness_3',
        '[name="maxDaysForNextUp"]': 'date_range',
        '[name="enableRewatchingInNextUp"]': 'repeat',
        '[name="libraryPageSize"]': 'view_module',
        '.chkHidePlayedFromLatest': 'visibility_off',
        '.chkEnableGamepad': 'gamepad',
        '.chkSmoothScroll': 'swap_vert'
    };

    function admin() { return !!(window.vidazmoAdministrar && window.vidazmoAdministrar.es()); }

    /* La app Vidazmo se presenta con un número suelto; la oficial, con 2.7.3 */
    function esVidazmo() { return !!(window.NativeShell && window.NativeShell.openClientSettings) && /^\d+$/.test(window.ApiClient.appVersion()); }

    function hay(pagina, c) { return c === 'admin' ? admin() : c === 'favoritos' ? !!window.vidazmoFicha : CATEGORIAS[c].app ? !!(window.VidazmoApp && window.VidazmoApp[CATEGORIAS[c].app]) : !!pagina.querySelector(CATEGORIAS[c].enlace); }

    var PARTES = ['video', 'audio', 'capitulos'];
    var parte = 'video';
    try { parte = sessionStorage.getItem('vidazmo-ajustes-parte') || parte; } catch (e) { /* sin guardar */ }
    if (PARTES.indexOf(parte) < 0) parte = 'video';

    function ir(pagina, c, donde) {
        buscado = donde ? { donde: donde, hasta: Date.now() + 8000 } : null;
        if (c === 'admin') return window.vidazmoAdministrar.abrir();
        if (CATEGORIAS[c].app) return window.VidazmoApp[CATEGORIAS[c].app]();
        if (c === 'favoritos') {
            // Está en esta misma página
            var campo = pagina.querySelector('.vidazmo-buscar input');
            campo.value = '';
            campo.dispatchEvent(new Event('input'));
            pagina.querySelector('.vidazmo-ajustes-corazon').scrollIntoView({ block: 'center' });
            pagina.querySelector('.vidazmo-ajustes-corazon').focus({ preventScroll: true });
            return;
        }
        if (PARTES.indexOf(c) >= 0) {
            parte = c;
            try { sessionStorage.setItem('vidazmo-ajustes-parte', c); } catch (e) { /* solo se pierde al recargar */ }
        }
        var e = pagina.querySelector(CATEGORIAS[c].enlace);
        if (e) e.click();
    }

    /* ---- Piezas ---- */
    function fila(donde, dibujo, titulo, detalle, accion) {
        var b = el('button', 'vidazmo-ajustes-fila');
        b.type = 'button';
        b.appendChild(dibujo);
        var t = el('span', 'vidazmo-ajustes-texto');
        t.appendChild(el('strong', '', titulo));
        if (detalle) t.appendChild(el('small', '', detalle));
        b.appendChild(t);
        b.appendChild(icono('chevron_right'));
        b.addEventListener('click', accion);
        donde.appendChild(b);
        return b;
    }

    /* Una palanca. Quien salva películas de «Se va pronto» no puede esconder el corazón: las perdería */
    function corazon(donde) {
        var b = fila(donde, globo('favoritos'), CATEGORIAS.favoritos.titulo, CATEGORIAS.favoritos.detalle, function () {
            if (b.getAttribute('aria-disabled') === 'true') return;
            var si = b.getAttribute('aria-checked') !== 'true';
            b.setAttribute('aria-checked', si);
            b.setAttribute('aria-disabled', 'true');
            window.vidazmoFicha.esconderCorazon(!si).then(poner, function () {
                poner({ escondido: si });
                b.querySelector('small').textContent = 'No se ha podido guardar. Prueba otra vez.';
            });
        });
        b.classList.add('vidazmo-ajustes-corazon');
        b.lastChild.replaceWith(el('span', 'vidazmo-ajustes-palanca'));
        b.setAttribute('role', 'switch');
        b.setAttribute('aria-checked', 'true');
        b.setAttribute('aria-disabled', 'true');
        function poner(r) {
            b.setAttribute('aria-checked', !r.escondido || !!r.salva);
            b.querySelector('small').textContent = r.salva ? 'No se puede esconder: con él salvas películas de «Se va pronto»' : CATEGORIAS.favoritos.detalle;
            if (!r.salva) b.removeAttribute('aria-disabled');
        }
        window.vidazmoFicha.corazon(true).then(poner);
    }

    function grupo(donde) {
        var g = el('div', 'vidazmo-ajustes-grupo');
        donde.appendChild(g);
        return g;
    }

    function globo(c) { return window.vidazmoGlobo(CATEGORIAS[c].dibujo || 'person', CATEGORIAS[c].color || '#1565c0'); }

    /* ---- Buscador ---- */
    function llano(t) { return t.toLowerCase().normalize('NFD').replace(/[\u0300-\u036f]/g, ''); }

    var DE_MAS = /^(el|la|los|las|un|una|de|del|en|a|y|o|que|mi|me|se|al|por|para|con)$/;

    function buscar(pagina, texto) {
        var todas = llano(texto).split(/[^a-z0-9.ñ]+/).filter(Boolean);
        var palabras = todas.filter(function (p) { return !DE_MAS.test(p); });
        if (!palabras.length) palabras = todas;
        // En singular también vale: «subtitulo», «capitulos»
        palabras = palabras.map(function (p) { return p.length > 4 ? p.replace(/(es|s)$/, '') : p; });
        var listas = [];
        function mira(nombre, otras, cosa) {
            var n = ' ' + llano(nombre);
            var o = ' ' + llano(otras);
            var nota = 0;
            for (var i = 0; i < palabras.length; i++) {
                if (n.indexOf(' ' + palabras[i]) >= 0) nota += 3;
                else if (o.indexOf(' ' + palabras[i]) >= 0) nota += 1;
                else if (palabras[i].length > 3 && (n + o).indexOf(palabras[i]) >= 0) nota += 0.5;
                else return;
            }
            cosa.nota = nota;
            cosa.nombre = nombre;
            listas.push(cosa);
        }
        Object.keys(CATEGORIAS).forEach(function (c) {
            if (c !== 'favoritos' && hay(pagina, c)) mira(CATEGORIAS[c].titulo, CATEGORIAS[c].detalle || '', { c: c, detalle: CATEGORIAS[c].detalle, extra: 0.4 });
        });
        OPCIONES.forEach(function (o) {
            // Las raras sin nombre propio no se enseñan: se llegaría a algo que no se entiende
            if (o[5] === 'vidazmo' && !esVidazmo()) return;
            if (o[2] && hay(pagina, o[0])) mira(o[2], o[3] + ' ' + CATEGORIAS[o[0]].titulo, { c: o[0], donde: o[1], detalle: CATEGORIAS[o[0]].titulo, extra: o[4] ? -0.4 : 0 });
        });
        return listas.sort(function (a, b) { return (b.nota + b.extra) - (a.nota + a.extra); }).slice(0, 12);
    }

    /* ---- Lo que hay puesto ahora, a la vista sin entrar ---- */
    var idiomas = null;
    try { idiomas = new Intl.DisplayNames(['es'], { type: 'language', fallback: 'none' }); } catch (e) { /* se queda el nombre de Jellyfin */ }

    function idioma(codigo) {
        if (!idiomas || !/^[a-z]{2,3}$/.test(codigo || '')) return '';
        try {
            var n = idiomas.of(codigo);
            return n ? n.charAt(0).toUpperCase() + n.slice(1) : '';
        } catch (e) { return ''; }
    }

    function puesto(c) {
        if (c === 'app' && esVidazmo()) return 'Vidazmo ' + window.ApiClient.appVersion();
        if (!quien || !quien.Configuration) return '';
        var f = quien.Configuration;
        if (c === 'video') {
            // En casa y fuera se guardan aparte; se enseña la de donde se está si se sabe, y si no, nada
            var sin = localStorage.getItem('enableautobitratebitrate-Video-false');
            var tope = Number(localStorage.getItem('maxbitrate-Video-false'));
            if (sin === 'false' && tope) return 'Fuera de casa, hasta ' + Math.round(tope / 1e5) / 10 + ' Mbps';
            return sin === 'false' ? '' : 'Automática';
        }
        if (c === 'audio') return idioma(f.AudioLanguagePreference) || (f.AudioLanguagePreference ? '' : 'Cualquier idioma');
        if (c === 'subtitulos') {
            var modo = ELEGIR[1][1][f.SubtitleMode];
            if (f.SubtitleMode === 'None') return 'Nunca';
            return [idioma(f.SubtitleLanguagePreference), modo].filter(Boolean).join(' · ');
        }
        if (c === 'capitulos') return f.EnableNextEpisodeAutoPlay === false ? 'El siguiente no se pone solo' : 'El siguiente se pone solo';
        return '';
    }

    /* ---- Página de Ajustes ---- */
    var ultimo = ''; // al volver de una opción, la búsqueda sigue puesta

    function sueltas(pagina) {
        // Lo que añaden otros complementos
        // «Descargas» no es un ajuste: está en el panel lateral
        var mias = Object.keys(CATEGORIAS).map(function (c) { return CATEGORIAS[c].enlace; }).filter(Boolean).concat('.downloadManager').join(',');
        return Array.from(pagina.querySelectorAll('.readOnlyContent > .verticalSection:first-child > a, .readOnlyContent > .verticalSection:first-child > button'))
            .filter(function (a) { return !a.matches(mias); });
    }

    function pintar(pagina, caja, quien) {
        caja.textContent = '';
        caja.appendChild(el('h1', '', 'Ajustes'));
        var b = el('div', 'vidazmo-buscar');
        b.appendChild(icono('search'));
        var campo = el('input');
        campo.type = 'search';
        campo.placeholder = 'Buscar un ajuste';
        campo.setAttribute('aria-label', 'Buscar un ajuste');
        campo.autocomplete = 'off';
        campo.enterKeyHint = 'search';
        campo.value = ultimo;
        b.appendChild(campo);
        caja.appendChild(b);
        var salida = el('div', 'vidazmo-buscar-salida');
        salida.setAttribute('aria-live', 'polite');
        caja.appendChild(salida);
        var todo = el('div', 'vidazmo-ajustes-todo');
        caja.appendChild(todo);

        fila(grupo(todo), window.vidazmoCara(quien), quien.Name, 'Mi cuenta: foto y contraseña', function () { ir(pagina, 'cuenta'); }).classList.add('vidazmo-ajustes-yo');
        if (admin()) fila(grupo(todo), globo('admin'), CATEGORIAS.admin.titulo, CATEGORIAS.admin.detalle, function () { ir(pagina, 'admin'); });
        [0, 1, 2].forEach(function (n) {
            var cs = Object.keys(CATEGORIAS).filter(function (c) { return CATEGORIAS[c].grupo === n && hay(pagina, c); });
            if (!cs.length) return;
            todo.appendChild(el('h2', 'vidazmo-ajustes-rotulo', GRUPOS[n]));
            var g = grupo(todo);
            cs.forEach(function (c) {
                if (c === 'favoritos') return corazon(g);
                var v = puesto(c);
                var b = fila(g, globo(c), CATEGORIAS[c].titulo, v || CATEGORIAS[c].detalle, function () { ir(pagina, c); });
                if (v) b.classList.add('vidazmo-ajustes-puesto');
            });
        });
        var otras = sueltas(pagina);
        if (otras.length) {
            var g = grupo(todo);
            otras.forEach(function (a) {
                var t = a.querySelector('.listItemBodyText');
                var je = a.id === 'jellyfinEnhancedUserPrefsLink';
                fila(g, window.vidazmoGlobo(je ? 'auto_awesome' : 'extension', '#4a5568'), je ? 'Extras' : (t || a).textContent.trim(), je ? 'Jellyfin Enhanced: atajos, etiquetas y más' : '', function () { a.click(); });
            });
        }

        function mirar() {
            ultimo = campo.value;
            var hayTexto = !!campo.value.trim();
            todo.hidden = hayTexto;
            salida.textContent = '';
            if (!hayTexto) return;
            var r = buscar(pagina, campo.value);
            if (!r.length) return salida.appendChild(el('p', 'vidazmo-papelera-texto', 'No sale nada con eso. Prueba con otra palabra: «idioma», «calidad», «letra»…'));
            var g = grupo(salida);
            r.forEach(function (x) { fila(g, globo(x.c), x.nombre, x.detalle, function () { ir(pagina, x.c, x.donde); }); });
        }
        campo.addEventListener('input', mirar);
        campo.addEventListener('keydown', function (e) { if (e.key === 'Enter') campo.blur(); });
        mirar();
    }

    var quien = null;
    var vez = 0; // sube cada vez que se vuelve a leer lo que hay puesto
    var pide = '';

    function pagina() {
        var a = window.ApiClient;
        var id = a && a.accessToken() && a.getCurrentUserId();
        document.querySelectorAll('#myPreferencesMenuPage').forEach(function (p) {
            var perfil = p.querySelector('.lnkUserProfile');
            if (!id || !perfil || raiz.classList.contains('layout-tv')) return;
            // Los ajustes de otra persona, vistos desde el panel, como los da Jellyfin
            var ajenos = perfil.getAttribute('href').indexOf(id) < 0;
            p.classList.toggle('vidazmo-ajustes-ajenos', ajenos);
            if (ajenos) return;
            if (!quien || quien.Id !== id) {
                if (pide !== id) {
                    pide = id;
                    ultimo = '';
                    a.getUser(id).then(function (u) { quien = u; pronto(); }).catch(function () { setTimeout(function () { pide = ''; pronto(); }, 3000); });
                }
            }
            // Sin esperar la respuesta: el nombre ya está en la página, y lo demás se pone al llegar
            var sabido = quien && quien.Id === id;
            var nombre = p.querySelector('.headerUsername');
            var u = sabido ? quien : { Id: id, Name: (nombre && nombre.textContent.trim()) || 'Mi cuenta' };
            var caja = p.querySelector('.vidazmo-ajustes-pagina');
            // Se vuelve a pintar solo si cambia lo que hay (otro complemento tarda en llegar)
            var firma = [id, sabido, admin(), vez, sueltas(p).length, Object.keys(CATEGORIAS).filter(function (c) { return hay(p, c); })].join();
            if (caja && caja.dataset.firma === firma) return;
            if (!caja) {
                caja = el('div', 'vidazmo-ajustes-pagina');
                p.querySelector('.readOnlyContent').parentNode.appendChild(caja);
            }
            caja.dataset.firma = firma;
            pintar(p, caja, u);
        });
    }

    /* ---- Dentro de cada categoría: nombre arriba, opciones con nombre claro y las raras aparte ---- */
    var buscado = null;
    var CAMPO = '.selectContainer, .inputContainer, .checkboxContainer, .sliderContainer-settings, .MuiFormControl-root';

    function caja(e) {
        var c = e.closest(CAMPO);
        // Los de la página de aspecto llevan uno dentro de otro
        while (c && c.parentElement.closest('.MuiFormControl-root')) c = c.parentElement.closest('.MuiFormControl-root');
        return c;
    }

    /* Se cambia el texto, sin quitar el nodo: es de Jellyfin */
    function decir(l, nombre) {
        var t = l && Array.from(l.childNodes).filter(function (n) { return n.nodeType === 3 && n.nodeValue.trim(); })[0];
        if (t && t.nodeValue !== nombre) t.nodeValue = nombre;
    }

    function nombrar(c, nombre) { decir(c.querySelector('.selectLabel, .inputLabel, .checkboxLabel, .sliderLabel, .MuiFormControlLabel-label, .MuiInputLabel-root'), nombre); }

    /* Títulos de apartado, por algo que hay dentro */
    var APARTADOS = [['#selectAudioLanguage', 'Sonido'], ['.chkEpisodeAutoPlay', 'Capítulos'], ['#selectSubtitleLanguage', 'Idioma y cuándo salen'], ['#selectTextSize', 'Cómo se ven'], ['#selectHomeSection1', 'Filas, de arriba abajo'],
        ['#display-settings-language-label', 'Idioma'], ['#display-settings-theme-label', 'Colores y movimiento'], ['[name="maxDaysForNextUp"]', 'Seguir viendo'], ['[name="enableItemDetailsBanner"]', 'Fichas']];

    /* Lo que se elige en algunas listas, dicho más claro. El valor que se guarda no cambia */
    var ELEGIR = [
        ['.segmentTypeAction', { None: 'No hacer nada', AskToSkip: 'Botón de saltar', Skip: 'Saltarlo solo' }],
        ['#selectSubtitlePlaybackMode', { Default: 'Según el archivo', Smart: 'Audio en otro idioma', OnlyForced: 'Solo los forzados', Always: 'Siempre', None: 'Nunca' }]
    ];

    /* Los idiomas, en español y por orden. Jellyfin los da en inglés */
    function ordenar(l) {
        var firma = l.options.length + '';
        if (!idiomas || l.options.length < 3 || l.dataset.orden === firma) return;
        var valor = l.value;
        // Los de siempre, arriba: hay casi 500
        var suelen = ['spa', 'eng', 'jpn', 'fre', 'fra', 'ita', 'ger', 'deu', 'por', 'kor', 'cat', 'glg', 'baq', 'eus'];
        function lugar(o) { var i = suelen.indexOf(o.value); return i < 0 ? 99 : i; }
        var vistos = {};
        var todas = Array.from(l.options);
        todas.forEach(function (o) {
            var n = idioma(o.value);
            // Dos variantes del mismo (español y español de América): la segunda se queda con su nombre
            if (n && !vistos[n]) { vistos[n] = true; o.textContent = n; }
        });
        // Las primeras («Cualquier idioma», «Original») no son idiomas
        todas.filter(function (o) { return /^[a-z]{2,3}(-|$)/.test(o.value); })
            .sort(function (a, b) { return lugar(a) - lugar(b) || a.textContent.localeCompare(b.textContent, 'es'); })
            .forEach(function (o) { l.appendChild(o); });
        l.value = valor;
        l.dataset.orden = firma;
    }

    function dentro() {
        document.querySelectorAll('.userPreferencesPage form').forEach(function (f) {
            var p = f.closest('.userPreferencesPage');
            if (p.classList.contains('userPasswordPage') || raiz.classList.contains('layout-tv')) return;
            var c = f.querySelector('#selectAudioLanguage') ? parte : f.querySelector('#selectSubtitleLanguage') ? 'subtitulos'
                : f.querySelector('#selectHomeSection1') ? 'inicio' : { displayPreferencesPage: 'aspecto', controlsPreferencesPage: 'mando', quickConnectPreferencesPage: 'conectar' }[p.id] || '';
            // Una que Jellyfin añada y aquí no se conozca
            p.classList.toggle('vidazmo-ajustes-ajenos', !c);
            if (!c) return;
            if (!p.classList.contains('vidazmo-ajustes-dentro')) p.classList.add('vidazmo-ajustes-dentro');
            var raras = 0;
            var trozos = PARTES.indexOf(c) >= 0;
            var mios = [];
            OPCIONES.forEach(function (o) {
                if (!o[1] || (trozos ? PARTES.indexOf(o[0]) < 0 : o[0] !== c)) return;
                var e = f.querySelector(o[1]);
                var k = e && caja(e);
                if (!k) return;
                k.classList.toggle('vidazmo-fuera', o[0] !== c);
                mios.push(k);
                if (o[5]) return;
                if (o[2]) {
                    nombrar(k, o[2]);
                    // Con el nombre basta. Se deja la explicación de cuándo salen los subtítulos, que cambia al elegir
                    if (!o[4] && o[1] !== '#selectSubtitlePlaybackMode') k.classList.add('vidazmo-clara');
                }
                if (k.dataset.dibujo !== (DIBUJOS[o[1]] || 'tune')) k.dataset.dibujo = DIBUJOS[o[1]] || 'tune';
                if (o[4] && o[0] === c) {
                    raras++;
                    if (!k.classList.contains('vidazmo-rara')) k.classList.add('vidazmo-rara');
                }
            });
            // Lo que Jellyfin añada y aquí no se conozca, con la imagen
            if (trozos) f.querySelectorAll(CAMPO).forEach(function (k) { if (mios.indexOf(k) < 0 && !k.parentElement.closest(CAMPO)) k.classList.toggle('vidazmo-fuera', c !== 'video'); });
            f.querySelectorAll('#selectAudioLanguage, #selectSubtitleLanguage').forEach(ordenar);
            ELEGIR.forEach(function (x) {
                f.querySelectorAll(x[0] + ' option').forEach(function (n) { if (x[1][n.value]) decir(n, x[1][n.value]); });
            });
            f.querySelectorAll('select[id^="selectHomeSection"]').forEach(function (n) { nombrar(caja(n), 'Fila ' + n.id.slice(17)); caja(n).dataset.dibujo = 'view_day'; });
            APARTADOS.forEach(function (x) {
                var a = f.querySelector(x[0]);
                a = a && (a.closest('.verticalSection') || a.closest('form > .MuiStack-root > .MuiStack-root'));
                if (a) decir(a.querySelector('h2'), x[1]);
            });
            f.querySelectorAll('.mediaSegmentActionContainer').forEach(function (n) { decir(n.previousElementSibling, 'Intros, créditos y resúmenes'); });
            // Un apartado sin nada de aquí se esconde entero, y si todo lo suyo es raro, sale con las raras
            // También cuenta como vacío si lo único que hay no va en este aparato
            f.querySelectorAll('.verticalSection, .mediaSegmentActionContainer').forEach(function (s) {
                var campos = Array.from(s.querySelectorAll(CAMPO)).filter(function (x) { return !x.parentElement.closest(CAMPO); });
                if (!campos.length) return;
                var de = campos.filter(function (x) { return !x.classList.contains('vidazmo-fuera') && !(x.closest('.hide') && f.contains(x.closest('.hide'))); });
                s.classList.toggle('vidazmo-fuera', !de.length);
                s.classList.toggle('vidazmo-rara', !!de.length && de.every(function (x) { return x.classList.contains('vidazmo-rara'); }));
                if (s.matches('.mediaSegmentActionContainer') && s.previousElementSibling) s.previousElementSibling.classList.toggle('vidazmo-fuera', !de.length);
            });
            var mas = f.querySelector('.vidazmo-ajustes-mas');
            if (mas) mas.hidden = !raras;
            var cabeza = f.querySelector('.vidazmo-ajustes-cabeza');
            if (cabeza && cabeza.dataset.c === c) return;
            if (cabeza) cabeza.remove();
            cabeza = el('div', 'vidazmo-ajustes-cabeza');
            cabeza.dataset.c = c;
            cabeza.appendChild(globo(c));
            cabeza.appendChild(el('h1', '', CATEGORIAS[c].titulo));
            f.prepend(cabeza);
            f.dataset.desde = Date.now();
            // Un código no se manda hasta que se pulsa el botón
            if (f.requestSubmit && c !== 'conectar') f.classList.add('vidazmo-solo');
            f.style.setProperty('--vidazmo-tono', CATEGORIAS[c].color);
            var guardar = f.querySelector('button[type="submit"]');
            if (mas || !guardar) return;
            mas = el('button', 'vidazmo-ajustes-mas', 'Más opciones');
            mas.type = 'button';
            mas.hidden = !raras;
            mas.addEventListener('click', function () { ver(f); });
            guardar.before(mas);
        });
    }

    function ver(f) {
        var si = f.classList.toggle('vidazmo-todas');
        f.querySelector('.vidazmo-ajustes-mas').textContent = si ? 'Menos opciones' : 'Más opciones';
    }

    /* Lleva a la opción buscada y la marca un momento */
    function llevar() {
        if (!buscado) return;
        if (Date.now() > buscado.hasta) { buscado = null; return; }
        var e = Array.from(document.querySelectorAll('.userPreferencesPage form')).map(function (f) { return f.querySelector(buscado.donde); }).filter(Boolean)[0];
        var c = e && caja(e);
        var f = c && c.closest('form');
        if (!c || !f.querySelector('.vidazmo-ajustes-cabeza') || !f.offsetParent) return setTimeout(pronto, 150);
        if (c.classList.contains('vidazmo-rara') && !f.classList.contains('vidazmo-todas')) ver(f);
        // Las que no van en este aparato, Jellyfin las esconde al terminar de cargar
        if (!c.offsetParent) return setTimeout(pronto, 150);
        buscado = null;
        setTimeout(function () {
            c.scrollIntoView({ block: 'center' });
            // La página puede crecer mientras termina de cargar
            setTimeout(function () { if (c.isConnected) c.scrollIntoView({ block: 'center' }); }, 700);
            c.classList.add('vidazmo-buscada');
            setTimeout(function () { c.classList.remove('vidazmo-buscada'); }, 2600);
        }, 250);
    }

    /* ---- Se guarda solo ----
       Se usa el guardado de Jellyfin, que manda el formulario entero, y su aviso sale solo si ha ido bien */
    var porGuardar = null;
    var reloj;

    /* Con el formulario a medio cargar se guardarían opciones en blanco */
    function cargado(f) {
        var l = f.querySelector('#selectAudioLanguage, #selectSubtitleLanguage');
        if (l) return l.options.length > 1 && (l.id !== 'selectAudioLanguage' || !!f.querySelector('.segmentTypeAction'));
        var o = f.querySelector('.viewOrderList');
        return !o || !!o.children.length || Date.now() - Number(f.dataset.desde) > 4000;
    }

    function guardar() {
        clearTimeout(reloj);
        var f = porGuardar;
        porGuardar = null;
        if (!f || !f.isConnected) return;
        if (!cargado(f)) return apuntar(f, 500);
        f.requestSubmit();
    }

    function apuntar(f, espera) {
        porGuardar = f;
        clearTimeout(reloj);
        reloj = setTimeout(guardar, espera);
    }

    function propio(e) { return e.target.closest && e.target.closest('.vidazmo-ajustes-dentro form.vidazmo-solo'); }

    // Jellyfin lanza avisos de cambio al rellenar la página: esos no son de la persona
    document.addEventListener('change', function (e) { var f = e.isTrusted && propio(e); if (f) apuntar(f, 350); });
    document.addEventListener('input', function (e) { var f = e.isTrusted && e.target.matches('input[type="number"], textarea') && propio(e); if (f) apuntar(f, 1000); });
    document.addEventListener('click', function (e) {
        var f = propio(e);
        // Subir o bajar una biblioteca en «Pantalla de inicio»
        if (f && e.target.closest('.viewOrderList button')) return apuntar(f, 600);
        // Las listas de «Aspecto» se abren fuera del formulario y no avisan
        if (e.target.closest('[role="option"]')) {
            f = Array.from(document.querySelectorAll('#displayPreferencesPage form.vidazmo-solo')).filter(function (x) { return x.offsetParent; })[0];
            if (f) apuntar(f, 350);
        } else if (!f) guardar();
    }, true);
    // Con el teclado, la lista de «Aspecto» elige sin pulsar
    document.addEventListener('keyup', function (e) { if (e.key === 'Enter' && document.querySelector('#displayPreferencesPage form.vidazmo-solo')) apuntar(document.querySelector('#displayPreferencesPage form.vidazmo-solo'), 350); });
    // Al salir, sin esperar
    window.addEventListener('popstate', guardar, true);
    document.addEventListener('visibilitychange', function () { if (document.hidden) guardar(); });

    /* ---- Arranque ---- */
    var enMenu = false;

    /* Al volver a Ajustes puede haber cambiado algo */
    function releer() {
        var id = quien.Id;
        window.ApiClient.getUser(id).then(function (u) {
            if (!quien || quien.Id !== id) return;
            quien = u;
            vez++;
            pronto();
        }).catch(function () { /* se queda lo de antes */ });
    }

    // Desde ya, los de Jellyfin no se ven ni mientras cargan (perfil.css)
    if (window.vidazmoCara) raiz.classList.add('vidazmo-ajustes-listos');
    var fallos = 0;
    var pendiente = false;
    function pronto() {
        if (pendiente) return;
        pendiente = true;
        setTimeout(function () {
            pendiente = false;
            var menu = /^#\/mypreferencesmenu/.test(location.hash);
            if (menu && !enMenu && quien) releer();
            enMenu = menu;
            if (!/^#\/(mypreferences|userprofile|quickconnect)/.test(location.hash)) return;
            try {
                pagina();
                dentro();
                llevar();
                fallos = 0;
            } catch (e) {
                console.debug('Vidazmo', e);
                // Mejor los de Jellyfin que una página en blanco, pero solo si no hay manera
                if (++fallos > 4) raiz.classList.remove('vidazmo-ajustes-listos');
                else setTimeout(pronto, 400);
            }
        }, 60);
    }

    document.addEventListener('vidazmo-jefe', pronto);
    window.addEventListener('hashchange', function () {
        pronto();
        setTimeout(pronto, 1500); // Jellyfin enseña y esconde opciones al terminar de cargar
    });
    function empezar() {
        new MutationObserver(pronto).observe(document.body, { childList: true, subtree: true });
        pronto();
    }
    if (document.body) empezar(); else document.addEventListener('DOMContentLoaded', empezar);
})();
