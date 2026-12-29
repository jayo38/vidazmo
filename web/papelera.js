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
        cabecera.appendChild(el('h2', '', 'Papelera'));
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
        if (!elementos.length) {
            lista.appendChild(el('p', 'vidazmo-papelera-texto', 'La papelera está vacía.'));
        } else {
            lista.appendChild(el('p', 'vidazmo-papelera-texto',
                'Lo borrado se guarda ' + d.dias + ' días. Ahora ocupa ' + tamano(d.tamano) + '.'));
        }
        elementos.forEach(function (x) { lista.appendChild(ficha(x)); });
    }

    function ficha(x) {
        var videos = x.videos || [];
        var f = el('div', 'vidazmo-papelera-ficha');
        var fila = el('div', 'vidazmo-papelera-fila');
        var datos = el('div', 'vidazmo-papelera-datos');
        datos.appendChild(el('strong', '', x.nombre));
        if (x.tipo === 'serie' && videos.length === 1) datos.appendChild(el('span', '', videos[0].nombre));
        datos.appendChild(el('span', '', [
            x.tipo === 'serie' ? 'Serie, ' + videos.length + (videos.length === 1 ? ' vídeo' : ' vídeos') : 'Película',
            tamano(x.tamano), 'borrado el ' + fecha(x.borrado)
        ].join(' · ')));
        datos.appendChild(el('span', '', 'Se elimina del todo el ' + fecha(x.se_elimina)));
        fila.appendChild(portada(x));
        fila.appendChild(datos);
        fila.appendChild(restaurar(videos.length > 1 ? 'Restaurar todo' : 'Restaurar', x.id, x.nombre));
        f.appendChild(fila);
        if (videos.length > 1) {
            var d = el('details', '');
            d.appendChild(el('summary', '', 'Elegir vídeos sueltos'));
            videos.forEach(function (v) {
                var l = el('div', 'vidazmo-papelera-fila');
                var t = el('div', 'vidazmo-papelera-datos');
                t.appendChild(el('span', '', v.nombre + ' · ' + tamano(v.tamano)));
                l.appendChild(t);
                l.appendChild(restaurar('Restaurar', v.id, v.nombre));
                d.appendChild(l);
            });
            f.appendChild(d);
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
