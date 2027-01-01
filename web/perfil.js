/* Quién está usando la app: panel lateral (al tocar la foto), cambio de perfil y pantalla de contraseña.
   El panel pulsa las entradas de los dos menús de Jellyfin, que siguen ahí escondidos: no se ven nunca, y si algo
   los abre, se cierran y sale el nuestro. */
(function () {
    'use strict';
    var raiz = document.documentElement;
    var yo = null;

    function api() { return window.ApiClient; }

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

    function boton(clase, accion) {
        var b = el('button', clase);
        b.type = 'button';
        b.addEventListener('click', accion);
        return b;
    }

    /* ---- Ojo para ver la contraseña ---- */
    function ojo(campo) {
        if (campo.parentNode.querySelector('.vidazmo-ojo')) return;
        var b = boton('vidazmo-ojo', function () {
            var ver = campo.type === 'password';
            campo.type = ver ? 'text' : 'password';
            pinta(ver);
            campo.focus({ preventScroll: true });
        });
        function pinta(ver) {
            b.textContent = '';
            b.appendChild(icono(ver ? 'visibility_off' : 'visibility'));
            b.setAttribute('aria-label', ver ? 'Ocultar la contraseña' : 'Ver la contraseña');
        }
        pinta(false);
        // Que el teclado no se cierre al tocarlo
        b.addEventListener('mousedown', function (e) { e.preventDefault(); });
        campo.parentNode.classList.add('vidazmo-con-ojo');
        campo.after(b);
        b.ocultar = function () { campo.type = 'password'; pinta(false); };
        return b;
    }

    /* ---- Cambiar de perfil sin pasar por «Cerrar sesión» ---- */
    function entrar(u, clave) {
        var a = api();
        var vieja = a.accessToken();
        var salida = a.getUrl('Sessions/Logout');
        // Primero se entra: si la contraseña está mal, se sigue con la sesión de antes
        return a.authenticateUserByName(u.Name, clave).then(function () {
            document.body.appendChild(el('div', 'vidazmo-entrando', 'Entrando…'));
            if (vieja && vieja !== a.accessToken()) {
                fetch(salida, { method: 'POST', keepalive: true, headers: { Authorization: 'MediaBrowser Token="' + vieja + '"' } }).catch(function () { /* caducará */ });
            }
            history.replaceState(null, '', location.pathname + location.search + '#/home');
            location.reload();
        });
    }

    function porque(e) {
        if (e && e.status === 401) return 'La contraseña no es esa.';
        if (e && e.status === 403) return 'Este usuario no puede entrar ahora.';
        return 'No se ha podido conectar con el servidor.';
    }

    function clave(u) {
        var capa = window.vidazmoCapas.abrir('vidazmo-clave', 'Contraseña de ' + u.Name);
        var atras = boton('vidazmo-papelera-atras', function () { window.vidazmoCapas.cerrar(); });
        atras.setAttribute('aria-label', 'Volver');
        atras.appendChild(icono('arrow_back'));
        capa.appendChild(atras);
        var f = el('form', 'vidazmo-clave-caja');
        var cara = window.vidazmoCara(u);
        f.appendChild(cara);
        capa.style.setProperty('--vidazmo-color', cara.style.getPropertyValue('--vidazmo-color'));
        f.appendChild(el('h2', '', u.Name));
        // Para los gestores de contraseñas
        var quien = el('input', 'vidazmo-escondido');
        quien.type = 'text';
        quien.autocomplete = 'username';
        quien.value = u.Name;
        quien.tabIndex = -1;
        quien.setAttribute('aria-hidden', 'true');
        f.appendChild(quien);
        var hueco = el('div', 'vidazmo-clave-campo');
        var campo = el('input');
        campo.type = 'password';
        campo.placeholder = 'Contraseña';
        campo.setAttribute('aria-label', 'Contraseña');
        campo.autocomplete = 'current-password';
        hueco.appendChild(campo);
        ojo(campo);
        f.appendChild(hueco);
        var mal = el('p', 'vidazmo-ajustes-mal');
        mal.setAttribute('role', 'alert');
        f.appendChild(mal);
        var si = el('button', 'vidazmo-clave-entrar', 'Entrar');
        si.type = 'submit';
        f.appendChild(si);
        f.addEventListener('submit', function (e) {
            e.preventDefault();
            if (si.disabled) return;
            si.disabled = true;
            mal.textContent = '';
            entrar(u, campo.value).catch(function (x) {
                si.disabled = false;
                mal.textContent = porque(x);
                campo.select();
            });
        });
        capa.appendChild(f);
        campo.focus({ preventScroll: true });
    }

    /* ---- Panel lateral ---- */
    // Lo que ya tiene su sitio en Ajustes o en Administrador
    var EN_OTRO_SITIO = '[href^="#/userprofile"], [href="#/mypreferencesmenu"], [href="#/dashboard"], [href="#/metadata"], .vidazmo-papelera-entrada, .vidazmo-actualizar-entrada, #jellyfinEnhancedUserMenuLink, :has([data-testid="AppSettingsAltIcon"])';
    var CONOCIDAS = [
        ['[data-testid="DownloadIcon"]', 'download', 'Descargas'],
        ['[data-testid="PhonelinkLockIcon"]', 'phonelink_lock', 'Conectar otro aparato'],
        ['[data-testid="StorageIcon"]', 'dns', 'Cambiar de servidor'],
        ['[data-testid="LogoutIcon"]', 'logout', 'Cerrar sesión'],
        ['[data-testid="CloseIcon"]', 'close', 'Salir de la app']
    ];

    // El menú de Jellyfin (bibliotecas y demás) está escondido: lo que otros complementos pongan ahí, aquí
    var DE_OTROS = '.MuiDrawer-paper .jellyfinEnhancedSection .navMenuOption, .MuiDrawer-paper a.MuiListItemButton-root[target="_blank"]';

    function fila(donde, dibujo, texto, accion, clase) {
        var b = boton('vidazmo-panel-fila' + (clase ? ' ' + clase : ''), function () { window.vidazmoCapas.cerrar(accion); });
        b.appendChild(typeof dibujo === 'string' ? icono(dibujo) : dibujo);
        b.appendChild(el('span', '', texto));
        donde.appendChild(b);
        return b;
    }

    function acceso(donde, clase, dibujo, titulo, detalle, accion) {
        var b = boton('vidazmo-panel-acceso ' + clase, function () { window.vidazmoCapas.cerrar(accion); });
        b.appendChild(icono(dibujo));
        var t = el('span', 'vidazmo-panel-acceso-txt');
        t.appendChild(el('strong', '', titulo));
        t.appendChild(el('small', '', detalle));
        b.appendChild(t);
        donde.appendChild(b);
        return b;
    }

    function grupoPanel(panel, rotulo) {
        var g = el('div', 'vidazmo-panel-grupo');
        if (rotulo) g.appendChild(el('div', 'vidazmo-panel-rotulo', rotulo));
        panel.appendChild(g);
        return g;
    }

    function esSolicitud(m, texto) {
        return /je-downloads|request/i.test((m.id || '') + ' ' + (m.className || '') + ' ' + (m.getAttribute('href') || ''))
            || /^(solicitudes|requests)$/i.test(texto);
    }

    // En las páginas de otros complementos (Solicitudes) Jellyfin quita ese menú: valen las últimas que hubo, que siguen funcionando
    var deOtros = [];
    function entradasDeOtros() {
        var ahora = [].slice.call(document.querySelectorAll(DE_OTROS));
        if (ahora.length) deOtros = ahora;
        return deOtros;
    }

    // Sin que suba: el menú escondido de Jellyfin se abre o se cierra con cualquier pulsación que le llegue
    function pulsarSuelta(m) {
        // En Solicitudes, Enhanced esconde la página con cualquier clic en algo de esta clase
        var menu = m.classList.contains('navMenuOption');
        m.classList.remove('navMenuOption');
        m.dispatchEvent(new MouseEvent('click', { bubbles: false, cancelable: true, view: window }));
        if (menu) m.classList.add('navMenuOption');
    }

    // Una entrada de otro complemento, tal cual
    function copiar(donde, m, pulsar) {
        var copia = m.cloneNode(true);
        var dibujo = copia.querySelector('svg, .material-icons, i, img');
        if (dibujo) {
            dibujo.remove();
            dibujo.classList.remove('navMenuOptionIcon');
            dibujo.removeAttribute('style');
        }
        var texto = copia.textContent.trim();
        if (texto) fila(donde, dibujo || 'extension', texto, function () { if (pulsar) pulsar(m); else m.click(); });
    }

    function perfiles(panel, cabeza, u) {
        api().getPublicUsers().then(function (l) {
            l = l.filter(function (x) { return x.Id !== u.Id; });
            if (!l.length || !panel.isConnected) return;
            var lista = el('div', 'vidazmo-panel-perfiles');
            lista.hidden = true;
            l.forEach(function (x) {
                var b = boton('vidazmo-panel-fila', function () {
                    if (x.HasPassword) return clave(x);
                    b.disabled = true;
                    entrar(x, '').catch(function (e) { b.disabled = false; b.lastChild.textContent = porque(e); });
                });
                b.appendChild(window.vidazmoCara(x));
                b.appendChild(el('span', '', x.Name));
                lista.appendChild(b);
            });
            cabeza.after(lista);
            var chip = cabeza.querySelector('small');
            chip.textContent = 'Cambiar perfil';
            chip.appendChild(icono('expand_more'));
            cabeza.disabled = false;
            cabeza.setAttribute('aria-expanded', 'false');
            cabeza.addEventListener('click', function () {
                lista.hidden = !lista.hidden;
                cabeza.setAttribute('aria-expanded', !lista.hidden);
            });
        }).catch(function (e) { console.debug('Vidazmo', e); });
    }

    function pintar(panel, u, menu) {
        panel.textContent = '';
        var cara = window.vidazmoCara(u);
        panel.style.setProperty('--vidazmo-color', cara.style.getPropertyValue('--vidazmo-color'));
        var cabeza = boton('vidazmo-panel-yo', function () { /* se pone al saber si hay más perfiles */ });
        cabeza.disabled = true;
        cabeza.appendChild(cara);
        var t = el('span', 'vidazmo-ajustes-texto');
        t.appendChild(el('strong', '', u.Name));
        t.appendChild(el('small'));
        cabeza.appendChild(t);
        panel.appendChild(cabeza);
        perfiles(panel, cabeza, u);

        var accesos = el('div', 'vidazmo-panel-accesos');
        panel.appendChild(accesos);

        var conf = grupoPanel(panel, 'Configuración');
        fila(conf, 'tune', 'Ajustes', function () { location.hash = '#/mypreferencesmenu'; }, 'vidazmo-panel-dest');
        if (window.vidazmoAdministrar && window.vidazmoAdministrar.es()) fila(conf, 'shield', 'Administrador', window.vidazmoAdministrar.abrir);
        if (window.vidazmoPuedeComprobar && window.vidazmoPuedeComprobar()) fila(conf, 'sync', 'Comprobar actualizaciones', window.vidazmoComprobar);

        var solPropia = window.vidazmoSolicitudes && window.vidazmoSolicitudes.activo();
        var extras = grupoPanel(panel, 'Extras');
        var solicitud = null;
        entradasDeOtros().forEach(function (m) {
            var texto = m.textContent.trim();
            if (!solicitud && esSolicitud(m, texto)) {
                solicitud = m;
                return;
            }
            copiar(extras, m, pulsarSuelta);
        });

        var conexion = grupoPanel(panel, 'Conexión');
        var salirBtn = null;
        menu.querySelectorAll('[role="menuitem"]').forEach(function (m) {
            // La de Enhanced ya sale arriba, salvo si se ha entrado directamente en una página sin ese menú
            if (m.matches(EN_OTRO_SITIO) && (m.id !== 'jellyfinEnhancedUserMenuLink' || deOtros.length)) return;
            var c = CONOCIDAS.filter(function (x) { return m.querySelector(x[0]); })[0];
            if (c) {
                if (c[1] === 'download') return acceso(accesos, 'vidazmo-acceso-verde', 'download_done', 'Descargas', 'Sin internet', function () { m.click(); });
                if (c[1] === 'logout') { salirBtn = m; return; }
                return fila(conexion, c[1], c[2], function () { m.click(); });
            }
            copiar(extras, m);
        });

        if (solPropia) {
            var nPend = window.vidazmoSolicitudes.pendientes();
            acceso(accesos, 'vidazmo-acceso-azul', 'movie_filter', 'Solicitudes', nPend > 0 ? (nPend === 1 ? '1 pendiente' : nPend + ' pendientes') : 'Pedir títulos', function () { window.vidazmoSolicitudes.abrir(); });
        } else if (solicitud) {
            acceso(accesos, 'vidazmo-acceso-azul', 'movie_filter', 'Solicitudes', 'Pedir títulos', function () { pulsarSuelta(solicitud); });
        }

        if (salirBtn) {
            var pie = el('div', 'vidazmo-panel-pie');
            fila(pie, 'logout', 'Cerrar sesión', function () { salirBtn.click(); }, 'vidazmo-panel-salir');
            panel.appendChild(pie);
        }
    }

    function abrir(menu, u) {
        var fondo = window.vidazmoCapas.abrir('vidazmo-panel-fondo', 'Menú', function () {
            // Se va hacia el lado, como ha venido
            var sombra = fondo.cloneNode(true);
            sombra.classList.add('vidazmo-panel-sale');
            sombra.setAttribute('aria-hidden', 'true');
            sombra.inert = true;
            document.body.appendChild(sombra);
            setTimeout(function () { sombra.remove(); }, 170);
        });
        fondo.addEventListener('click', function (e) { if (e.target === fondo) window.vidazmoCapas.cerrar(); });
        var panel = el('div', 'vidazmo-panel');
        fondo.appendChild(panel);
        pintar(panel, u, menu);
        var x = 0;
        var y = 0;
        fondo.addEventListener('touchstart', function (e) { x = e.touches[0].clientX; y = e.touches[0].clientY; }, { passive: true });
        fondo.addEventListener('touchend', function (e) {
            var t = e.changedTouches[0];
            if (t.clientX - x > 60 && Math.abs(t.clientY - y) < 60) window.vidazmoCapas.cerrar();
        }, { passive: true });
        panel.tabIndex = -1;
        panel.focus({ preventScroll: true });
        return panel;
    }

    function puede() { return !!(window.vidazmoCapas && window.vidazmoCara) && !raiz.classList.contains('layout-tv'); }

    // Falso si no se puede
    function abrirPanel() {
        var menu = document.getElementById('app-user-menu');
        if (!menu || !puede() || !api().getCurrentUserId()) return false;
        if (document.querySelector('.vidazmo-panel-fondo:not(.vidazmo-panel-sale)')) return true;
        // Recién abierta la app puede no saberse aún quién es: sale igual, y el nombre llega después
        var sabido = yo && yo.Id === api().getCurrentUserId();
        var panel = abrir(menu, sabido ? yo : { Id: api().getCurrentUserId(), Name: 'Mi cuenta' });
        // Por si ha cambiado la foto o el nombre
        api().getCurrentUser(false).then(function (u) {
            yo = u;
            if (!sabido && panel.isConnected) pintar(panel, u, menu);
        }).catch(function () { /* vale el que había */ });
        return true;
    }

    /* ---- Los menús de Jellyfin: escondidos (perfil.css) y sin manera de abrirse ---- */
    // El lateral se reconoce por su enlace a Favoritos; el del panel de administración es otro y se queda
    function lateral() {
        var a = document.querySelector('.MuiDrawer-root a[href$="/home?tab=1"]');
        return a && a.closest('.MuiDrawer-root');
    }

    var cerrado = 0;
    function cerrarViejos() {
        if (!puede()) return;
        [lateral(), document.getElementById('app-user-menu')].forEach(function (m) {
            if (!m || m.classList.contains('MuiModal-hidden') || !m.classList.contains('MuiModal-root')) return;
            // Mientras se cierra sigue pareciendo abierto, y otro toque lo volvería a abrir
            if (Date.now() - cerrado < 600) { setTimeout(cerrarViejos, 650); return; }
            var fuera = m.querySelector('.MuiBackdrop-root');
            if (!fuera) return;
            cerrado = Date.now();
            fuera.click();
            setTimeout(abrirPanel, 0);
        });
    }

    window.addEventListener('click', function (e) {
        var b = e.target.closest && e.target.closest('button');
        // La foto y, mientras no se esconde, el botón de las tres rayas
        if (!b || !(b.matches('[aria-controls="app-user-menu"]') || (b.matches('header *') && b.querySelector('[data-testid="MenuIcon"]') && lateral())) || !abrirPanel()) return;
        e.preventDefault();
        e.stopImmediatePropagation();
    }, true);

    // En el móvil, también deslizando hacia la izquierda desde cualquier sitio. Encima de un carrusel manda el carrusel, hasta que llega al final
    function quedaFila(donde) {
        for (var e = donde; e && e !== document.body; e = e.parentElement) {
            if (e.scrollWidth - e.clientWidth - e.scrollLeft > 4 && /auto|scroll/.test(getComputedStyle(e).overflowX)) return true;
        }
        return false;
    }

    var dedo = null;
    window.addEventListener('touchstart', function (e) {
        // La franja con la que Jellyfin abre el suyo
        if (e.target.closest && e.target.closest('.PrivateSwipeArea-root') && puede() && lateral()) e.stopImmediatePropagation();
        var t = e.touches[0];
        var vale = e.touches.length === 1 && raiz.classList.contains('vidazmo-con-nav') && e.target.closest
            && !document.querySelector('.vidazmo-panel-fondo, .MuiModal-root:not(.MuiModal-hidden), .dialogContainer, [aria-modal="true"], .selectionCommandsPanel, #jellyfin-enhanced-panel')
            && (t.clientX > window.innerWidth - 24 || !(e.target.closest('input, textarea, select, [role="slider"], .vidazmo-mando') || quedaFila(e.target)));
        dedo = vale ? { x: t.clientX, y: t.clientY } : null;
    }, { passive: true, capture: true });
    window.addEventListener('touchmove', function (e) {
        if (!dedo) return;
        var t = e.touches[0];
        var x = dedo.x - t.clientX;
        var y = Math.abs(t.clientY - dedo.y);
        if (!dedo.mio) {
            if (Math.max(Math.abs(x), y) < 8) return;
            // Se decide una vez: si no va claramente de lado, es para bajar por la página
            if (e.touches.length > 1 || x < y * 1.5) { dedo = null; return; }
            dedo.mio = true;
        }
        // El gesto es del panel: que no mueva además la fila o la portada de debajo
        e.stopImmediatePropagation();
        if (e.cancelable) e.preventDefault();
        if (x < 36) return;
        dedo = null;
        abrirPanel();
    }, { passive: false, capture: true });

    /* ---- Pantalla de entrada: al elegir a alguien, su foto y solo la contraseña ---- */
    var elegido = null;
    document.addEventListener('click', function (e) {
        if (!e.target.closest) return;
        var c = e.target.closest('#divUsers .card');
        if (c) {
            var datos = c.querySelector('.cardContent');
            var foto = c.querySelector('.cardImageContainer');
            elegido = { Id: datos.getAttribute('data-userid'), Name: datos.getAttribute('data-username'), foto: foto && foto.style.backgroundImage };
        } else if (e.target.closest('#loginPage .btnManual, #loginPage .btnCancel')) elegido = null;
        else return;
        setTimeout(entrada, 0);
    }, true);

    function entrada() {
        if (raiz.classList.contains('layout-tv')) return;
        document.querySelectorAll('#loginPage').forEach(function (p) {
            var f = p.querySelector('.manualLoginForm');
            var campo = p.querySelector('#txtManualPassword');
            if (!f || !campo) return;
            ojo(campo);
            var con = !!(elegido && window.vidazmoCara && !f.classList.contains('hide') && p.querySelector('#txtManualName').value === elegido.Name);
            if (p.classList.contains('vidazmo-login-perfil') !== con) p.classList.toggle('vidazmo-login-perfil', con);
            var puesto = f.querySelector('.vidazmo-login-quien');
            if (puesto && (!con || puesto.dataset.id !== elegido.Id)) { puesto.remove(); puesto = null; }
            if (!con) {
                var b = campo.parentNode.querySelector('.vidazmo-ojo');
                if (f.classList.contains('hide') && campo.type !== 'password' && b) b.ocultar();
                return;
            }
            if (puesto) return;
            puesto = el('div', 'vidazmo-login-quien');
            puesto.dataset.id = elegido.Id;
            var cara = window.vidazmoCara(elegido);
            if (elegido.foto) {
                cara.style.backgroundImage = elegido.foto;
                cara.removeAttribute('data-vidazmo-letra');
            }
            puesto.appendChild(cara);
            puesto.appendChild(el('h2', '', elegido.Name));
            f.prepend(puesto);
        });
    }

    /* ---- Arranque ---- */
    function revisar() {
        if (raiz.classList.contains('vidazmo-propio') !== puede()) raiz.classList.toggle('vidazmo-propio', puede());
        cerrarViejos();
        entradasDeOtros();
        var a = api();
        var id = a && a.accessToken() && a.getCurrentUserId();
        if (id && (!yo || yo.Id !== id) && revisar.pide !== id) {
            revisar.pide = id;
            a.getCurrentUser().then(function (u) { yo = u; }).catch(function () { revisar.pide = null; });
        }
        if (window.vidazmoAdministrar && id) window.vidazmoAdministrar.es(); // para que esté sabido al abrir el panel
        entrada();
    }

    var pendiente = false;
    function pronto() {
        if (pendiente) return;
        pendiente = true;
        setTimeout(function () {
            pendiente = false;
            try { revisar(); } catch (e) { console.debug('Vidazmo', e); }
        }, 80);
    }

    function empezar() {
        new MutationObserver(pronto).observe(document.body, { childList: true, subtree: true });
        // Al abrir uno de sus menús, Jellyfin bloquea el desplazamiento de la página
        new MutationObserver(cerrarViejos).observe(document.body, { attributes: true, attributeFilter: ['style'] });
        if (puede()) raiz.classList.add('vidazmo-propio');
        pronto();
    }
    if (document.body) empezar(); else document.addEventListener('DOMContentLoaded', empezar);
})();
