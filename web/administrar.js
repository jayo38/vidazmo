/* Ajustes > Vidazmo: lo básico de usuarios y del servidor en una pantalla sencilla. Solo para administradores.
   No añade permisos: usa las mismas direcciones que el Panel de control, y Jellyfin comprueba quién lo pide. */
(function () {
    'use strict';
    var COMPLEMENTO = '5a0c9b1e-6d0b-4c55-9f5e-1d2a7c0e38b4';
    var jefe = { id: '', es: false };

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

    function traer(ruta, datos) { return api().getJSON(api().getUrl(ruta, datos)); }

    function mandar(ruta, cuerpo, tipo) {
        return api().ajax({
            type: tipo || 'POST', url: api().getUrl(ruta),
            data: cuerpo ? JSON.stringify(cuerpo) : undefined, contentType: cuerpo ? 'application/json' : undefined
        });
    }

    /* La app Vidazmo se presenta con un número suelto; la oficial, con 2.7.3 */
    function esVidazmo() {
        return !!(window.NativeShell && window.NativeShell.openClientSettings) && /^\d+$/.test(api().appVersion());
    }

    /* ---- Piezas ---- */
    function pantalla(titulo, alCerrar) {
        var p = window.vidazmoCapas.abrir('vidazmo-ajustes', titulo, alCerrar);
        var cabecera = el('div', 'vidazmo-papelera-cabecera');
        var atras = boton('vidazmo-papelera-atras', function () { window.vidazmoCapas.cerrar(); });
        atras.setAttribute('aria-label', 'Volver');
        atras.appendChild(icono('arrow_back'));
        cabecera.appendChild(atras);
        cabecera.appendChild(el('h2', '', titulo));
        p.appendChild(cabecera);
        var aviso = el('div', 'vidazmo-papelera-aviso');
        aviso.setAttribute('role', 'status');
        p.appendChild(aviso);
        var cuerpo = el('div', 'vidazmo-ajustes-cuerpo');
        p.appendChild(cuerpo);
        atras.focus({ preventScroll: true });
        cuerpo.avisar = function (texto, malo) {
            aviso.textContent = texto || '';
            aviso.classList.toggle('vidazmo-papelera-error', !!malo);
        };
        cuerpo.titulo = function (t) { cabecera.querySelector('h2').textContent = t; };
        return cuerpo;
    }

    function grupo(donde, titulo) {
        if (titulo) donde.appendChild(el('h3', '', titulo));
        var g = el('div', 'vidazmo-ajustes-grupo');
        donde.appendChild(g);
        return g;
    }

    function textos(titulo, detalle) {
        var t = el('span', 'vidazmo-ajustes-texto');
        t.appendChild(el('strong', '', titulo));
        if (detalle) t.appendChild(el('small', '', detalle));
        return t;
    }

    function fila(donde, dibujo, titulo, detalle, accion, clase) {
        var b = boton('vidazmo-ajustes-fila' + (clase ? ' ' + clase : ''), accion);
        b.appendChild(typeof dibujo === 'string' ? icono(dibujo) : dibujo);
        b.appendChild(textos(titulo, detalle));
        donde.appendChild(b);
        return b;
    }

    /* guardar(valor) devuelve una promesa. Si falla, vuelve a como estaba */
    function interruptor(donde, titulo, detalle, valor, guardar, cuerpo) {
        var b = boton('vidazmo-ajustes-fila', function () {
            if (b.getAttribute('aria-disabled') === 'true') return;
            var nuevo = b.getAttribute('aria-checked') !== 'true';
            b.setAttribute('aria-checked', nuevo);
            b.setAttribute('aria-disabled', 'true');
            cuerpo.avisar('');
            Promise.resolve(guardar(nuevo)).catch(function (e) {
                b.setAttribute('aria-checked', !nuevo);
                if (e !== 'cancelado') fallo(cuerpo, e);
            }).then(function () { b.removeAttribute('aria-disabled'); });
        });
        b.setAttribute('role', 'switch');
        b.setAttribute('aria-checked', !!valor);
        b.appendChild(textos(titulo, detalle));
        b.appendChild(el('span', 'vidazmo-ajustes-palanca'));
        donde.appendChild(b);
        return b;
    }

    function fallo(cuerpo, e, texto) {
        console.debug('Vidazmo', e);
        cuerpo.avisar(texto || (e && e.status === 403 ? 'Jellyfin no deja hacer ese cambio.' : 'No se ha podido guardar. Mira la conexión y prueba otra vez.'), true);
        cuerpo.parentNode.scrollTop = 0;
    }

    /* Ventana pequeña. pintar(caja, hecho) pone lo de dentro; la promesa se cumple con hecho(valor) y falla con 'cancelado' */
    function ventana(titulo, pintar) {
        return new Promise(function (bien, mal) {
            var valor;
            var listo = false;
            var fondo = window.vidazmoCapas.abrir('vidazmo-hoja vidazmo-ajustes-ventana', titulo, function () { if (!listo) mal('cancelado'); });
            fondo.addEventListener('click', function (e) { if (e.target === fondo) window.vidazmoCapas.cerrar(); });
            var caja = el('form', 'vidazmo-hoja-caja');
            caja.appendChild(el('h2', '', titulo));
            fondo.appendChild(caja);
            pintar(caja, function (v) {
                valor = v;
                listo = true;
                window.vidazmoCapas.cerrar(function () { bien(valor); });
            });
        });
    }

    function botones(caja, texto, peligro) {
        var f = el('div', 'vidazmo-ajustes-botones');
        var no = boton('vidazmo-papelera-boton', function () { window.vidazmoCapas.cerrar(); });
        no.textContent = 'Cancelar';
        var si = el('button', 'vidazmo-papelera-boton ' + (peligro ? 'vidazmo-ajustes-peligro' : 'vidazmo-ajustes-si'), texto);
        si.type = 'submit';
        f.appendChild(no);
        f.appendChild(si);
        caja.appendChild(f);
        return no;
    }

    function confirmar(titulo, texto, si, peligro) {
        return ventana(titulo, function (caja, hecho) {
            caja.appendChild(el('p', 'vidazmo-hoja-texto', texto));
            var no = botones(caja, si, peligro);
            caja.addEventListener('submit', function (e) { e.preventDefault(); hecho(true); });
            no.focus({ preventScroll: true });
        });
    }

    /* campos: [{ nombre, etiqueta, valor }]. revisar(valores) devuelve el texto de lo que esté mal.
       casillas: { nombre, etiqueta, opciones: [{ Id, Name }] }, todas sin marcar; da los Id marcados */
    function pedir(titulo, texto, campos, si, revisar, casillas) {
        return ventana(titulo, function (caja, hecho) {
            if (texto) caja.appendChild(el('p', 'vidazmo-hoja-texto', texto));
            var entradas = {};
            // Arriba: abajo la taparía el teclado del móvil
            caja.parentNode.classList.add('vidazmo-ajustes-escribir');
            campos.forEach(function (c) {
                var l = el('label', 'vidazmo-ajustes-campo', c.etiqueta);
                var i = el('input');
                // La contraseña se ve: la escribe el administrador para dársela a otra persona
                i.type = 'text';
                i.value = c.valor || '';
                i.autocomplete = 'off';
                i.setAttribute('autocapitalize', 'none');
                i.spellcheck = false;
                l.appendChild(i);
                caja.appendChild(l);
                entradas[c.nombre] = i;
            });
            var marcas = [];
            if (casillas) {
                var g = el('fieldset', 'vidazmo-ajustes-casillas');
                g.appendChild(el('legend', '', casillas.etiqueta));
                casillas.opciones.forEach(function (o) {
                    var l = el('label');
                    var c = el('input');
                    c.type = 'checkbox';
                    c.value = o.Id;
                    l.appendChild(c);
                    l.appendChild(el('span', '', o.Name));
                    g.appendChild(l);
                    marcas.push(c);
                });
                caja.appendChild(g);
            }
            var mal = el('p', 'vidazmo-hoja-texto vidazmo-ajustes-mal');
            mal.setAttribute('role', 'alert');
            caja.appendChild(mal);
            botones(caja, si);
            caja.addEventListener('submit', function (e) {
                e.preventDefault();
                var v = {};
                Object.keys(entradas).forEach(function (k) { v[k] = entradas[k].value.trim(); });
                if (casillas) v[casillas.nombre] = marcas.filter(function (c) { return c.checked; }).map(function (c) { return c.value; });
                var pega = revisar(v);
                mal.textContent = pega || '';
                if (!pega) hecho(v);
            });
            entradas[campos[0].nombre].focus({ preventScroll: true });
        });
    }

    /* ---- Usuarios ---- */
    function cara(u) {
        var c = el('span', 'vidazmo-ajustes-cara');
        if (u.PrimaryImageTag) {
            var i = el('img');
            i.alt = '';
            i.src = api().getUserImageUrl(u.Id, { tag: u.PrimaryImageTag, type: 'Primary', width: 120 });
            c.appendChild(i);
        } else if (window.vidazmoLetra) window.vidazmoLetra(c, u.Name);
        return c;
    }

    function visto(u) {
        if (!u.LastActivityDate) return 'No ha entrado nunca';
        var d = new Date(u.LastActivityDate);
        var dias = Math.round((new Date().setHours(12, 0, 0, 0) - new Date(d).setHours(12, 0, 0, 0)) / 86400000);
        return 'Entró ' + (dias <= 0 ? 'hoy' : dias === 1 ? 'ayer' : dias < 30 ? 'hace ' + dias + ' días'
            : 'el ' + d.toLocaleDateString('es', { day: 'numeric', month: 'long', year: 'numeric' }));
    }

    function resumen(u) {
        var p = u.Policy;
        var n = (p.EnabledFolders || []).length;
        return [
            p.IsDisabled ? 'Desactivado' : p.IsAdministrator ? 'Administrador' : p.EnableAllFolders ? 'Todas las bibliotecas'
                : n === 1 ? '1 biblioteca' : n ? n + ' bibliotecas' : 'Ninguna biblioteca',
            visto(u)
        ].join(' · ');
    }

    function nombreMalo(nombre, usuarios, menos) {
        if (!nombre) return 'Escribe un nombre.';
        if (!/^(?!\s)[\p{L}\p{M}\p{N} \-'._@+]+$/u.test(nombre)) return 'El nombre solo puede llevar letras, números, espacios y - \' . _ @ +';
        if (usuarios.some(function (u) { return u.Id !== menos && u.Name.toLowerCase() === nombre.toLowerCase(); })) return 'Ya hay un usuario con ese nombre.';
    }

    function claveMala(clave) { return clave.length < 4 ? 'Pon una contraseña de 4 letras o números como mínimo.' : ''; }

    function crear(usuarios, cuerpo, recargar) {
        traer('Library/MediaFolders', { IsHidden: false }).then(function (b) {
            return pedir('Usuario nuevo', '', [{ nombre: 'nombre', etiqueta: 'Nombre' }, { nombre: 'clave', etiqueta: 'Contraseña' }], 'Crear', function (v) {
                return nombreMalo(v.nombre, usuarios) || claveMala(v.clave) || (v.bibliotecas.length ? '' : 'Marca al menos una biblioteca.');
            }, { nombre: 'bibliotecas', etiqueta: 'Qué bibliotecas puede ver', opciones: b.Items });
        }).then(function (v) {
            return crearlo('Users/New', { Name: v.nombre, Password: v.clave }).then(function (u) {
                // Jellyfin lo crea viéndolo todo: se limita enseguida y, si no se puede, no se deja creado
                var p = u.Policy;
                p.EnableAllFolders = false;
                p.EnabledFolders = v.bibliotecas;
                return mandar('Users/' + u.Id + '/Policy', p).catch(function (e) {
                    return mandar('Users/' + u.Id, null, 'DELETE').then(function () { throw e; });
                }).then(function () {
                    recargar();
                    usuario(u.Id, recargar, 'Usuario creado. Solo ve las bibliotecas que has marcado.');
                });
            });
        }).catch(function (e) { if (e !== 'cancelado') fallo(cuerpo, e, 'No se ha podido crear el usuario.'); });
    }

    /* Con respuesta */
    function crearlo(ruta, cuerpo) {
        return api().ajax({ type: 'POST', url: api().getUrl(ruta), data: JSON.stringify(cuerpo), contentType: 'application/json', dataType: 'json' });
    }

    function usuario(id, alVolver, saludo) {
        var cuerpo = pantalla('Usuario', alVolver);
        var yo = id === api().getCurrentUserId();
        var cola = Promise.resolve();

        // De uno en uno y sobre lo último guardado: así no se pisa nada
        function cambiar(f) {
            var p = cola.then(function () { return traer('Users/' + id); }).then(function (u) {
                f(u.Policy);
                return mandar('Users/' + id + '/Policy', u.Policy);
            });
            cola = p.catch(function () { /* ya se avisa */ });
            return p;
        }

        function pintar(u, bibliotecas, usuarios) {
            var p = u.Policy;
            cuerpo.textContent = '';
            cuerpo.titulo(u.Name);
            var arriba = el('div', 'vidazmo-ajustes-quien');
            arriba.appendChild(cara(u));
            arriba.appendChild(el('span', '', (yo ? 'Eres tú · ' : '') + visto(u)));
            cuerpo.appendChild(arriba);

            var g = grupo(cuerpo);
            fila(g, 'edit', 'Cambiar el nombre', u.Name, function () {
                pedir('Cambiar el nombre', '', [{ nombre: 'nombre', etiqueta: 'Nombre', valor: u.Name }], 'Guardar', function (v) {
                    return nombreMalo(v.nombre, usuarios, id);
                }).then(function (v) {
                    if (v.nombre === u.Name) return;
                    return traer('Users/' + id).then(function (x) {
                        x.Name = v.nombre;
                        return api().ajax({ type: 'POST', url: api().getUrl('Users', { userId: id }), data: JSON.stringify(x), contentType: 'application/json' });
                    }).then(cargar);
                }).catch(function (e) { if (e !== 'cancelado') fallo(cuerpo, e); });
            });
            fila(g, 'lock', yo ? 'Cambiar mi contraseña' : 'Poner otra contraseña', yo ? 'En tu perfil' : '', function () {
                if (yo) return salir('#/userprofile');
                pedir('Contraseña de ' + u.Name, 'Se cerrará su sesión en todos sus aparatos y tendrá que entrar con la nueva.', [{ nombre: 'clave', etiqueta: 'Contraseña nueva' }], 'Guardar', function (v) {
                    return claveMala(v.clave);
                }).then(function (v) {
                    return api().ajax({ type: 'POST', url: api().getUrl('Users/Password', { userId: id }), data: JSON.stringify({ NewPw: v.clave }), contentType: 'application/json' })
                        .then(function () { cuerpo.avisar('Contraseña cambiada.'); });
                }).catch(function (e) { if (e !== 'cancelado') fallo(cuerpo, e); });
            });

            var b = grupo(cuerpo, 'Qué puede ver');
            var sueltas = el('div', 'vidazmo-ajustes-sueltas');
            interruptor(b, 'Todas las bibliotecas', 'También las que añadas más adelante', p.EnableAllFolders, function (si) {
                return cambiar(function (x) {
                    x.EnableAllFolders = si;
                    // Al quitar «todas» se parte de todas marcadas
                    if (!si) x.EnabledFolders = bibliotecas.map(function (l) { return l.Id; });
                }).then(function () { pintarSueltas(si, bibliotecas.map(function (l) { return l.Id; })); });
            }, cuerpo);
            b.appendChild(sueltas);
            function pintarSueltas(todas, tiene) {
                sueltas.textContent = '';
                if (todas) return;
                bibliotecas.forEach(function (l) {
                    interruptor(sueltas, l.Name, '', tiene.indexOf(l.Id) >= 0, function (si) {
                        return cambiar(function (x) {
                            x.EnabledFolders = (x.EnabledFolders || []).filter(function (f) { return f !== l.Id; }).concat(si ? [l.Id] : []);
                        });
                    }, cuerpo);
                });
            }
            pintarSueltas(p.EnableAllFolders, p.EnabledFolders || []);

            var q = grupo(cuerpo, 'Qué puede hacer');
            interruptor(q, 'Descargar', 'Guardar películas y capítulos en su aparato', p.EnableContentDownloading, function (si) {
                return cambiar(function (x) { x.EnableContentDownloading = si; });
            }, cuerpo);
            interruptor(q, 'Borrar', 'Borrar películas y series del servidor, y usar la papelera', p.EnableContentDeletion, function (si) {
                return cambiar(function (x) { x.EnableContentDeletion = si; });
            }, cuerpo);
            interruptor(q, 'Salir en la pantalla de entrada', 'Su nombre aparece al iniciar sesión, sin tener que escribirlo', !p.IsHidden, function (si) {
                return cambiar(function (x) { x.IsHidden = !si; });
            }, cuerpo);
            if (yo) return;
            interruptor(q, 'Administrador', 'Puede cambiarlo todo, también a los demás usuarios', p.IsAdministrator, function (si) {
                return (si ? confirmar('¿Hacer administrador a ' + u.Name + '?', 'Podrá borrar contenido, cambiar los ajustes y crear o quitar usuarios.', 'Hacer administrador') : Promise.resolve())
                    .then(function () { return cambiar(function (x) { x.IsAdministrator = si; }); })
                    // El complemento le da el permiso de borrar un momento después
                    .then(function () { return new Promise(function (r) { setTimeout(r, si ? 1200 : 0); }); }).then(cargar);
            }, cuerpo);

            var z = grupo(cuerpo, 'Quitar');
            if (!p.IsAdministrator) {
                interruptor(z, 'Desactivar', 'No puede entrar, pero se guarda lo que ha visto', p.IsDisabled, function (si) {
                    return cambiar(function (x) { x.IsDisabled = si; });
                }, cuerpo);
            }
            fila(z, 'delete', 'Borrar usuario', '', function () {
                confirmar('¿Borrar a ' + u.Name + '?', 'Se pierde lo que ha visto y sus favoritos. No se puede deshacer. Las películas y series no se tocan.', 'Borrar usuario', true).then(function () {
                    return mandar('Users/' + id, null, 'DELETE').then(function () { window.vidazmoCapas.cerrar(); });
                }).catch(function (e) { if (e !== 'cancelado') fallo(cuerpo, e, 'No se ha podido borrar el usuario.'); });
            }, 'vidazmo-ajustes-rojo');
        }

        function cargar() {
            return Promise.all([traer('Users/' + id), traer('Library/MediaFolders', { IsHidden: false }), traer('Users')]).then(function (r) {
                if (cuerpo.isConnected) pintar(r[0], r[1].Items, r[2]);
            }).catch(function (e) { fallo(cuerpo, e, 'No se ha podido cargar el usuario.'); });
        }
        cuerpo.appendChild(el('p', 'vidazmo-papelera-texto', 'Cargando…'));
        if (saludo) cuerpo.avisar(saludo);
        cargar();
    }

    /* ---- Pantalla principal ---- */
    /* Cierra todas las pantallas y va a otra página */
    function salir(ruta) {
        var abiertas = document.querySelectorAll('.vidazmo-ajustes').length;
        (function una() {
            window.vidazmoCapas.cerrar(function () { if (--abiertas > 0) una(); else location.hash = ruta; });
        })();
    }

    function abrir() {
        var cuerpo = pantalla('Vidazmo');
        var g = grupo(cuerpo, 'Usuarios');
        g.appendChild(el('p', 'vidazmo-papelera-texto', 'Cargando…'));

        function usuarios() {
            return traer('Users').then(function (l) {
                g.textContent = '';
                l.sort(function (a, b) { return a.Name.localeCompare(b.Name, 'es'); }).forEach(function (u) {
                    fila(g, cara(u), u.Name, resumen(u), function () { usuario(u.Id, usuarios); }).appendChild(icono('chevron_right'));
                });
                fila(g, 'person_add', 'Añadir usuario', '', function () { crear(l, cuerpo, usuarios); });
            }).catch(function (e) { fallo(cuerpo, e, 'No se han podido cargar los usuarios.'); });
        }
        usuarios();

        var r = grupo(cuerpo, 'Ajustes rápidos');
        var cola = Promise.resolve();
        traer('Plugins/' + COMPLEMENTO + '/Configuration').then(function (c) {
            [
                ['CalidadEnApp', 'Calidad automática en la app de Jellyfin', 'Sube y baja según la conexión, en Android. La app Vidazmo ya lo hace siempre'],
                ['CalidadEnTele', 'Calidad automática en la tele', 'Al enviar con Chromecast'],
                ['SubtitulosEnEspanol', 'Subtítulos en español', 'Para los usuarios nuevos que no hayan elegido idioma'],
                ['ActualizarSolo', 'Actualizar Vidazmo solo', 'Cuando nadie esté viendo ni descargando nada']
            ].forEach(function (x) {
                interruptor(r, x[1], x[2], c[x[0]], function (si) {
                    // De uno en uno y sobre lo último guardado: así no se pisan
                    var p = cola.then(function () { return traer('Plugins/' + COMPLEMENTO + '/Configuration'); }).then(function (n) {
                        n[x[0]] = si;
                        return mandar('Plugins/' + COMPLEMENTO + '/Configuration', n);
                    });
                    cola = p.catch(function () { /* ya se avisa */ });
                    return p;
                }, cuerpo);
            });
        }).catch(function (e) { fallo(cuerpo, e, 'No se han podido cargar los ajustes.'); });

        if (esVidazmo()) {
            fila(grupo(cuerpo, 'Este móvil'), 'phone_android', 'Ajustes de la app', 'Reproductor, subtítulos, direcciones del servidor y versión', function () { window.NativeShell.openClientSettings(); })
                .appendChild(icono('chevron_right'));
        }

        var s = grupo(cuerpo, 'Servidor');
        fila(s, 'search', 'Buscar películas y series nuevas', 'Repasa todas las bibliotecas', function () {
            mandar('Library/Refresh').then(function () { cuerpo.avisar('Buscando. Lo nuevo irá saliendo en el inicio.'); cuerpo.parentNode.scrollTop = 0; })
                .catch(function (e) { fallo(cuerpo, e, 'No se ha podido empezar a buscar.'); });
        });
        if (window.vidazmoComprobar) fila(s, 'sync', 'Comprobar actualizaciones', '', window.vidazmoComprobar);
        fila(s, 'restart_alt', 'Reiniciar el servidor', 'Por seguridad, solo conectado por Tailscale', function () {
            traer('Sessions').catch(function () { return []; }).then(function (l) {
                var viendo = l.filter(function (x) { return x.NowPlayingItem; }).map(function (x) { return x.UserName; })
                    .filter(function (n, i, t) { return n && t.indexOf(n) === i; });
                return confirmar('¿Reiniciar el servidor?', viendo.length
                    ? 'Ahora mismo hay alguien viendo algo y se le cortará: ' + viendo.join(', ') + '.'
                    : 'Ahora no hay nadie viendo nada. Tarda menos de un minuto.', 'Reiniciar', viendo.length > 0);
            }).then(function () { return mandar('System/Restart'); }).catch(function (e) {
                if (e !== 'cancelado') fallo(cuerpo, e, e && e.status === 403
                    ? 'Por seguridad, solo se puede reiniciar conectado por Tailscale. Activa Tailscale en este aparato y prueba otra vez.' : 'No se ha podido reiniciar.');
            });
        });
        fila(s, 'dashboard', 'Panel de control completo', 'Todo lo demás, en Jellyfin', function () { salir('#/dashboard'); })
            .appendChild(icono('chevron_right'));
    }

    /* ---- Entrada en Ajustes ---- */
    function poner() {
        var a = api();
        var id = a && a.accessToken() && a.getCurrentUserId();
        if (id && jefe.id !== id) {
            jefe = { id: id, es: false };
            a.getCurrentUser().then(function (u) {
                if (jefe.id !== id) return;
                jefe.es = !!(u.Policy && u.Policy.IsAdministrator);
                poner();
            }).catch(function () { jefe = { id: '', es: false }; });
        }
        document.querySelectorAll('#myPreferencesMenuPage').forEach(function (pagina) {
            var perfil = pagina.querySelector('.lnkUserProfile');
            var puesta = pagina.querySelector('.vidazmo-ajustes-entrada');
            var movil = pagina.querySelector('.clientSettings');
            // Los ajustes de otra persona, vistos desde el panel, no llevan la entrada
            var mios = perfil && id && perfil.getAttribute('href').indexOf(id) >= 0;
            var toca = !!(mios && jefe.id === id && jefe.es && window.vidazmoCapas && !document.documentElement.classList.contains('layout-tv'));
            if (movil && esVidazmo()) {
                // Los de la app, dentro de Vidazmo; a quien no es administrador, con el nombre de la app
                movil.classList.toggle('vidazmo-ajustes-fuera', toca);
                var t = movil.querySelector('.listItemBodyText');
                if (t && t.textContent !== 'Vidazmo') t.textContent = 'Vidazmo';
            }
            if (!toca) {
                if (puesta) puesta.remove();
                return;
            }
            if (puesta) return;
            var e = perfil.cloneNode(true);
            e.className = perfil.className.replace('lnkUserProfile', '') + ' vidazmo-ajustes-entrada';
            e.setAttribute('href', '#');
            e.querySelector('.material-icons').className = 'material-icons listItemIcon listItemIcon-transparent tune';
            e.querySelector('.listItemBodyText').textContent = 'Vidazmo';
            e.addEventListener('click', function (x) {
                x.preventDefault();
                x.stopImmediatePropagation();
                abrir();
            }, true);
            perfil.after(e);
        });
    }

    var pendiente = false;
    function pronto() {
        if (pendiente) return;
        pendiente = true;
        setTimeout(function () {
            pendiente = false;
            try { poner(); } catch (e) { console.debug('Vidazmo', e); }
        }, 100);
    }

    function empezar() {
        new MutationObserver(pronto).observe(document.body, { childList: true, subtree: true });
        pronto();
    }
    if (document.body) empezar(); else document.addEventListener('DOMContentLoaded', empezar);
})();
