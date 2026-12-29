/* Papelera de Vidazmo: lo borrado hace poco, con un botón para restaurarlo. Solo para quien puede borrar. */
(function () {
    'use strict';
    var ICONO = 'M6 19c0 1.1.9 2 2 2h8c1.1 0 2-.9 2-2V7H6v12zM19 4h-3.5l-1-1h-5l-1 1H5v2h14V4z';
    var permitido = null; // usuario comprobado con permiso
    var mirado = null;
    var intentos = 0;
    var panel = null;

    function api() { return window.ApiClient; }

    function enviar(ruta, ids) {
        var a = api();
        return fetch(a.getUrl('Vidazmo/Papelera' + ruta), {
            method: ids ? 'POST' : 'GET',
            headers: {
                Authorization: 'MediaBrowser Client="Vidazmo", Device="Web", DeviceId="' + encodeURIComponent(a.deviceId())
                    + '", Version="1", Token="' + a.accessToken() + '"',
                'Content-Type': 'application/json'
            },
            body: ids ? JSON.stringify({ ids: ids }) : undefined
        });
    }

    function pedir(ruta, ids) {
        return enviar(ruta, ids).then(function (r) {
            return r.json().catch(function () { return {}; }).then(function (d) {
                if (r.ok) return d;
                var e = new Error(d.error || 'La papelera no responde. Prueba en un rato');
                e.codigo = r.status;
                throw e;
            });
        });
    }

    function el(tipo, clase, texto) {
        var e = document.createElement(tipo);
        if (clase) e.className = clase;
        if (texto) e.textContent = texto;
        return e;
    }

    /* La portada pide la sesión en una cabecera, así que no vale un <img> con la dirección */
    var portadas = {};
    function portada(x) {
        var caja = el('div', 'vidazmo-papelera-portada');
        caja.appendChild(el('span', 'material-icons ' + (x.tipo === 'serie' ? 'tv' : 'movie')));
        if (!x.portada) return caja;
        function pintarla() {
            portadas[x.id] = portadas[x.id] || enviar('/Portada/' + encodeURIComponent(x.id)).then(function (r) {
                if (!r.ok) throw new Error('Portada ' + r.status);
                return r.blob();
            }).then(function (b) { return URL.createObjectURL(b); });
            var esta = portadas;
            portadas[x.id].then(function (url) {
                if (esta !== portadas) return URL.revokeObjectURL(url);
                var i = el('img');
                i.alt = '';
                i.onload = function () { caja.textContent = ''; caja.appendChild(i); };
                i.src = url;
            }).catch(function (e) {
                delete esta[x.id];
                console.debug('Vidazmo', e);
            });
        }
        // Son grandes: solo las que se van viendo
        if (!window.IntersectionObserver) { pintarla(); return caja; }
        var o = new IntersectionObserver(function (v) {
            if (v.some(function (y) { return y.isIntersecting; })) { o.disconnect(); pintarla(); }
        }, { root: panel, rootMargin: '300px' });
        o.observe(caja);
        return caja;
    }

    function soltarPortadas() {
        Object.keys(portadas).forEach(function (k) {
            portadas[k].then(function (url) { URL.revokeObjectURL(url); }).catch(function () { /* no se bajó */ });
        });
        portadas = {};
    }

    function boton(texto, clase, accion) {
        var b = el('button', clase, texto);
        b.type = 'button';
        b.addEventListener('click', accion);
        return b;
    }

    function tamano(bytes) {
        var gb = (bytes || 0) / 1e9;
        return gb >= 1 ? gb.toLocaleString('es', { maximumFractionDigits: 1 }) + ' GB'
            : Math.max(1, Math.round((bytes || 0) / 1e6)) + ' MB';
    }

    function fecha(texto) {
        // Las fechas sin hora se leen como día local, no como UTC
        var d = new Date(/^\d{4}-\d\d-\d\d$/.test(texto) ? texto + 'T12:00:00' : texto);
        return isNaN(d) ? '' : d.toLocaleDateString('es', { day: 'numeric', month: 'long' });
    }

    /* ---- Pantalla ---- */
    function abrir() {
        if (panel) return;
        panel = el('div', 'vidazmo-papelera');
        panel.setAttribute('role', 'dialog');
        panel.setAttribute('aria-modal', 'true');
        panel.setAttribute('aria-label', 'Papelera');
        var cabecera = el('div', 'vidazmo-papelera-cabecera');
        var atras = boton('', 'vidazmo-papelera-atras', function () { history.back(); });
        atras.setAttribute('aria-label', 'Volver');
        atras.appendChild(el('span', 'material-icons arrow_back'));
        cabecera.appendChild(atras);
        var titulo = el('div', '');
        titulo.appendChild(el('h2', '', 'Papelera'));
        titulo.appendChild(el('span', 'vidazmo-papelera-resumen'));
        cabecera.appendChild(titulo);
        panel.appendChild(cabecera);
        var aviso = el('div', 'vidazmo-papelera-aviso');
        aviso.setAttribute('role', 'status');
        panel.appendChild(aviso);
        panel.appendChild(el('div', 'vidazmo-papelera-lista'));
        document.body.appendChild(panel);
        history.pushState(history.state, '', location.href);
        window.addEventListener('popstate', cerrar);
        // En la app, el botón atrás cierra la pantalla en vez de salir
        if (window.NavigationHelper) window.NavigationHelper.goBack = function () { history.back(); };
        document.addEventListener('keydown', tecla, true);
        atras.focus();
        cargar();
    }

    function cerrar() {
        if (!panel) return;
        panel.remove();
        soltarPortadas();
        panel = null;
        window.removeEventListener('popstate', cerrar);
        // Vuelve a valer el de la app, que está en su clase
        if (window.NavigationHelper) delete window.NavigationHelper.goBack;
        document.removeEventListener('keydown', tecla, true);
    }

    function tecla(e) {
        if (e.key === 'Escape') {
            e.preventDefault();
            e.stopPropagation();
            history.back();
        }
    }

    function avisar(texto, malo) {
        if (!panel) return;
        var a = panel.querySelector('.vidazmo-papelera-aviso');
        a.textContent = texto || '';
        a.classList.toggle('vidazmo-papelera-error', !!malo);
    }

    function cargar() {
        var esta = panel;
        var lista = panel.querySelector('.vidazmo-papelera-lista');
        if (!lista.firstChild) lista.appendChild(el('p', 'vidazmo-papelera-texto', 'Cargando…'));
        return pedir('').then(function (d) {
            if (panel === esta) pintar(lista, d);
        }).catch(function (e) {
            if (panel !== esta) return;
            lista.textContent = '';
            avisar(e.message, true);
            lista.appendChild(boton('Reintentar', 'vidazmo-papelera-boton', function () {
                lista.textContent = '';
                avisar('');
                cargar();
            }));
        });
    }

    function pintar(lista, d) {
        var elementos = d.elementos || [];
        lista.textContent = '';
        panel.querySelector('.vidazmo-papelera-resumen').textContent = elementos.length
            ? elementos.length + (elementos.length === 1 ? ' título' : ' títulos') + ' · ' + tamano(d.tamano) + ' · se guarda ' + d.dias + ' días' : '';
        if (!elementos.length) {
            var vacia = el('div', 'vidazmo-papelera-vacia');
            vacia.appendChild(el('span', 'material-icons delete_outline'));
            vacia.appendChild(el('strong', '', 'La papelera está vacía'));
            vacia.appendChild(el('span', '', 'Lo que borres se guarda aquí ' + (d.dias || 7) + ' días.'));
            lista.appendChild(vacia);
        }
        elementos.forEach(function (x) { lista.appendChild(ficha(x)); });
    }

    function queda(texto) {
        var d = new Date(/^\d{4}-\d\d-\d\d$/.test(texto) ? texto + 'T12:00:00' : texto);
        if (isNaN(d)) return '';
        var dias = Math.round((new Date(d).setHours(12, 0, 0, 0) - new Date().setHours(12, 0, 0, 0)) / 86400000);
        return dias <= 0 ? 'Se elimina hoy' : dias === 1 ? 'Queda 1 día' : 'Quedan ' + dias + ' días';
    }

    /* Una fila como las de una lista de Spotify. En las series, al tocarla salen los vídeos sueltos */
    function ficha(x) {
        var videos = x.videos || [];
        var varios = videos.length > 1;
        var f = el('div', 'vidazmo-papelera-ficha');
        var fila = el('div', 'vidazmo-papelera-fila');
        var datos = el('div', 'vidazmo-papelera-datos');
        datos.appendChild(el('strong', '', x.nombre));
        datos.appendChild(el('span', '', [
            queda(x.se_elimina),
            x.tipo !== 'serie' ? 'Película' : varios ? videos.length + ' vídeos' : videos.length ? videos[0].nombre : 'Serie',
            tamano(x.tamano)
        ].filter(Boolean).join(' · ')));
        datos.title = 'Borrado el ' + fecha(x.borrado) + '. Se elimina del todo el ' + fecha(x.se_elimina);
        var toca = varios ? boton('', 'vidazmo-papelera-abrir', function () {
            var abierta = f.classList.toggle('vidazmo-abierta');
            toca.setAttribute('aria-expanded', abierta);
        }) : el('div', 'vidazmo-papelera-abrir');
        toca.appendChild(portada(x));
        toca.appendChild(datos);
        if (varios) {
            toca.setAttribute('aria-expanded', 'false');
            toca.appendChild(el('span', 'material-icons expand_more'));
        }
        fila.appendChild(toca);
        fila.appendChild(restaurar('Restaurar', x.id, x.nombre));
        f.appendChild(fila);
        if (varios) {
            var sueltos = el('div', 'vidazmo-papelera-sueltos');
            videos.forEach(function (v) {
                var l = el('div', 'vidazmo-papelera-fila');
                var t = el('div', 'vidazmo-papelera-datos');
                t.appendChild(el('strong', '', v.nombre));
                t.appendChild(el('span', '', tamano(v.tamano)));
                l.appendChild(t);
                l.appendChild(restaurar('Restaurar', v.id, v.nombre));
                sueltos.appendChild(l);
            });
            f.appendChild(sueltos);
        }
        return f;
    }

    function restaurar(texto, id, nombre) {
        var b = boton(texto, 'vidazmo-papelera-boton', function () {
            var esta = panel;
            var todos = panel.querySelectorAll('.vidazmo-papelera-boton');
            todos.forEach(function (x) { x.disabled = true; });
            b.textContent = 'Restaurando…';
            avisar('');
            pedir('/Restaurar', [id]).then(function (r) {
                if (panel !== esta) return;
                var ya = r.ya_existian || 0;
                avisar(r.restaurados
                    ? 'Restaurado: ' + nombre + '. Jellyfin tarda alrededor de 1 minuto en mostrarlo.'
                        + (ya ? ' ' + ya + (ya === 1 ? ' vídeo ya estaba.' : ' vídeos ya estaban.') : '')
                    : 'No se ha cambiado nada: ya estaba en su sitio.');
                return cargar();
            }).catch(function (e) {
                if (panel !== esta) return;
                todos.forEach(function (x) { x.disabled = false; });
                b.textContent = texto;
                avisar(e.message, true);
            });
        });
        b.setAttribute('aria-label', texto + ': ' + nombre);
        return b;
    }

    /* ---- Entrada en los menús ---- */
    function entrada(modelo, clase, nombre, icono, dibujo, accion) {
        var a = modelo.cloneNode(true);
        a.classList.remove('vidazmo-papelera-entrada');
        a.classList.add(clase);
        a.classList.remove('btnSettings', 'editorViewMenu', 'Mui-selected', 'Mui-focusVisible');
        a.removeAttribute('data-itemid');
        a.removeAttribute('id');
        a.setAttribute('href', '#');
        var letra = a.querySelector('.material-icons');
        if (letra) letra.className = 'material-icons navMenuOptionIcon ' + icono;
        var svg = a.querySelector('svg');
        if (svg) {
            svg.removeAttribute('data-testid');
            svg.innerHTML = '<path d="' + dibujo + '"></path>';
        }
        var texto = a.querySelector('.navMenuOptionText, .MuiListItemText-root .MuiTypography-root, .MuiListItemText-root');
        if (!texto) return null;
        texto.textContent = nombre;
        a.addEventListener('click', function (e) {
            e.preventDefault();
            e.stopImmediatePropagation();
            var menu = a.closest('.MuiModal-root');
            var fondo = menu ? menu.querySelector('.MuiBackdrop-root') : document.querySelector('.tmla-mask');
            if (fondo) fondo.click();
            accion();
        }, true);
        return a;
    }
    window.vidazmoEntrada = entrada; // para actualizar.js

    function poner() {
        var id = api() && api().getCurrentUserId();
        document.querySelectorAll('.vidazmo-papelera-entrada').forEach(function (x) {
            if (!id || permitido !== id) x.remove();
        });
        if (!id || permitido !== id) return;
        ['#app-user-menu', '.mainDrawer'].forEach(function (donde) {
            document.querySelectorAll(donde).forEach(function (menu) {
                if (menu.querySelector('.vidazmo-papelera-entrada')) return;
                var modelo = menu.querySelector('a[href="#/metadata"]') || menu.querySelector('a[href="#/mypreferencesmenu"], .btnSettings');
                var nueva = modelo && entrada(modelo, 'vidazmo-papelera-entrada', 'Papelera', 'delete', ICONO, abrir);
                if (nueva) modelo.after(nueva);
            });
        });
    }

    /* Sale si el usuario puede borrar y el servidor tiene papelera (o la ha tenido: si se para, conviene saberlo) */
    function comprobar() {
        var a = api();
        var id = a && a.accessToken() && a.getCurrentUserId();
        if (!id || mirado === id) return;
        mirado = id;
        var clave = 'vidazmo-papelera-' + a.serverId();
        a.getCurrentUser().then(function (u) {
            if (!u.Policy || !u.Policy.EnableContentDeletion) return;
            return pedir('').then(function () {
                localStorage.setItem(clave, '1');
                permitido = id;
            }).catch(function (e) {
                if (e.codigo === 401 || e.codigo === 403) return;
                if (localStorage.getItem(clave)) { permitido = id; return; }
                // Puede ser un fallo de un momento: se prueba otra vez, cada vez más espaciado
                if (intentos++ < 6) setTimeout(function () { mirado = null; comprobar(); }, 5000 * intentos * intentos);
            });
        }).then(poner).catch(function (e) {
            mirado = null;
            console.debug('Vidazmo', e);
        });
    }

    var pendiente = false;
    function revisar() {
        if (pendiente) return;
        pendiente = true;
        setTimeout(function () {
            pendiente = false;
            try { comprobar(); poner(); } catch (e) { console.debug('Vidazmo', e); }
        }, 250);
    }

    document.addEventListener('DOMContentLoaded', function () {
        new MutationObserver(revisar).observe(document.body, { childList: true, subtree: true });
        revisar();
    });
})();
