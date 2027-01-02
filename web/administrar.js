/* Administrador: lo básico de usuarios y del servidor en una pantalla sencilla. Solo para administradores.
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

    /* Dibujos que van en un globo de color */
    var COLOR = { person_add: '#1f9d55', lock: '#a1580a', search: '#1976d2', delete: '#d9480f', edit: '#7b3fc4', sync: '#00838f', restart_alt: '#c62828', dashboard: '#4a5568', drive_file_move: '#1976d2', folder: '#a1580a', dns: '#00838f', movie_filter: '#1fa2f5', schedule: '#00838f', group: '#1976d2', vpn_key: '#a1580a' };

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
        b.appendChild(typeof dibujo === 'string' ? (COLOR[dibujo] ? window.vidazmoGlobo(dibujo, COLOR[dibujo]) : icono(dibujo)) : dibujo);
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
    function cara(u) { return window.vidazmoCara(u); }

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

    /* ---- Mover a otra carpeta, con Radarr y Sonarr ---- */
    /* El servidor contesta con { error } y en qué ha fallado */
    function motivo(e) {
        return (e && e.json ? e.json() : Promise.reject()).then(function (r) { return r.error; }).catch(function () { return ''; });
    }

    function falloDe(cuerpo, e) {
        if (e !== 'cancelado') motivo(e).then(function (m) { fallo(cuerpo, e, m); });
    }

    function gigas(n) {
        if (n == null) return '';
        var g = n / 1073741824;
        return (g >= 1024 ? (g / 1024).toFixed(1).replace('.', ',') + ' TB' : Math.round(g) + ' GB') + ' libres';
    }

    /* Una carpeta de la lista, con lo que le queda libre. actual: la que ya tiene, que no se puede elegir */
    function elegirCarpeta(titulo, carpetas, actual, ninguna) {
        return ventana(titulo, function (caja, hecho) {
            var g = el('div', 'vidazmo-ajustes-grupo');
            caja.appendChild(g);
            carpetas.forEach(function (x) {
                var suya = x.ruta === actual;
                var b = fila(g, 'folder', x.ruta, suya ? 'Está aquí' : x.disponible ? gigas(x.libre) : 'No disponible ahora', function () { hecho(x.ruta); });
                b.disabled = suya || !x.disponible;
            });
            if (ninguna) fila(g, 'folder', 'Ninguna', ninguna, function () { hecho(''); });
            var no = boton('vidazmo-papelera-boton', function () { window.vidazmoCapas.cerrar(); });
            no.textContent = 'Cancelar';
            caja.appendChild(el('div', 'vidazmo-ajustes-botones')).appendChild(no);
        });
    }

    /* Los carteles de la entrada. Esa imagen la ve cualquiera que abra la dirección: por eso se elige, y de fábrica no hay */
    function ajustesPortada() {
        var cuerpo = pantalla('Imágenes de la portada');
        cuerpo.appendChild(el('p', 'vidazmo-papelera-texto', 'Cargando…'));
        Promise.all([traer('Plugins/' + COMPLEMENTO + '/Configuration'), traer('Library/VirtualFolders')]).then(function (r) {
            if (!cuerpo.isConnected) return;
            var limpio = function (id) { return id.replace(/-/g, ''); };
            var elegidas = (r[0].PortadaBibliotecas || []).map(limpio);
            cuerpo.textContent = '';
            var g = grupo(cuerpo);
            g.appendChild(el('p', 'vidazmo-papelera-texto', 'Un fondo de carteles en la entrada. Lo ve cualquiera que abra la dirección, aunque no tenga cuenta. Salen solo las bibliotecas que enciendas, y nada para mayores de 13.'));
            var muestra = el('img', 'vidazmo-portada-muestra');
            muestra.alt = 'Así queda';
            function ver(hay) {
                muestra.hidden = !hay;
                if (hay) muestra.src = api().getUrl('Vidazmo/Portada', { t: Date.now() });
            }
            muestra.onerror = function () { muestra.hidden = true; };
            var turno = Promise.resolve();
            r[1].filter(function (b) { return b.CollectionType !== 'music' && b.CollectionType !== 'boxsets' && b.CollectionType !== 'playlists'; }).forEach(function (b) {
                var id = limpio(b.ItemId);
                interruptor(g, b.Name, '', elegidas.indexOf(id) >= 0, function (si) {
                    // De una en una: cada vez va la lista entera
                    var esta = turno.then(function () {
                        var nueva = elegidas.filter(function (x) { return x !== id; }).concat(si ? [id] : []);
                        return api().ajax({ type: 'POST', url: api().getUrl('Vidazmo/Portada'), data: JSON.stringify(nueva), contentType: 'application/json', dataType: 'json' }).then(function (x) {
                            elegidas = nueva;
                            ver(x.hay);
                            if (nueva.length && !x.hay) cuerpo.avisar('Con eso no hay carteles suficientes: la entrada queda con el fondo liso.');
                        });
                    });
                    turno = esta.catch(function () { /* lo dice el interruptor */ });
                    return esta;
                }, cuerpo);
            });
            cuerpo.appendChild(muestra);
            ver(elegidas.length);
        }).catch(function (e) { fallo(cuerpo, e, 'No se han podido cargar los ajustes.'); });
    }

    /* «Se va pronto»: el archivo lo escribe el programa que borra; aquí se dice dónde está y qué favoritos salvan */
    function ajustesSeVa() {
        var NADIE = '00000000000000000000000000000000';
        var cuerpo = pantalla('Se va pronto');
        var ruta = 'Plugins/' + COMPLEMENTO + '/Configuration';

        function guardar(cambios) {
            return traer(ruta).then(function (c) { return mandar(ruta, Object.assign(c, cambios)); }).then(cargar);
        }

        function pintar(c, usuarios, estado) {
            cuerpo.textContent = '';
            var b = grupo(cuerpo, 'Lo que se borra');
            fila(b, 'schedule', 'Avisar antes de borrar', c.SeVaDias ? 'Sigue ' + c.SeVaDias + ' días más, y después se borra solo' : 'No: se borra al momento', function () {
                ventana('Avisar antes de borrar', function (caja, hecho) {
                    caja.appendChild(el('p', 'vidazmo-hoja-texto', 'Al borrar una película o una serie entera, se puede seguir viendo estos días. En la Papelera se puede restaurar o borrar ya.'));
                    var l = el('div', 'vidazmo-ajustes-grupo');
                    caja.appendChild(l);
                    [3, 7, 14].forEach(function (n) { fila(l, 'schedule', n + ' días', '', function () { hecho(n); }); });
                    fila(l, 'block', 'No avisar', 'Se borra al momento', function () { hecho(0); });
                    var no = boton('vidazmo-papelera-boton', function () { window.vidazmoCapas.cerrar(); });
                    no.textContent = 'Cancelar';
                    caja.appendChild(el('div', 'vidazmo-ajustes-botones')).appendChild(no);
                }).then(function (v) { return guardar({ SeVaDias: v }); }).catch(function (e) { falloDe(cuerpo, e); });
            });
            interruptor(b, 'Avisar de lo que mueves', 'Lo que está en las carpetas del botón rápido de mover', c.SeVaCola, function (si) { return guardar({ SeVaCola: si }); }, cuerpo);
            var g = grupo(cuerpo, 'Lo que borra otro programa');
            g.appendChild(el('p', 'vidazmo-papelera-texto', 'Avisa a todos 14 días antes de que se borre una película. Estas no las borra Vidazmo, sino otro programa que deja la lista en un archivo.'));
            fila(g, 'folder', 'Archivo con la lista', !c.SeVaArchivo ? 'Sin poner: apagado' : estado.error || c.SeVaArchivo + ' · ' + estado.cuantas + (estado.cuantas === 1 ? ' película' : ' películas'), function () {
                pedir('Archivo con la lista', 'La ruta, tal como la ve Jellyfin. Vacío: apagado.', [{ nombre: 'r', etiqueta: 'Ruta', valor: c.SeVaArchivo }], 'Guardar', function () { return ''; })
                    .then(function (v) { return guardar({ SeVaArchivo: v.r }); }).catch(function (e) { falloDe(cuerpo, e); });
            });
            var id = (c.SeVaSalva || NADIE).replace(/-/g, '');
            var suyo = usuarios.find(function (u) { return u.Id === id; });
            fila(g, 'favorite', 'Quién puede salvarlas', suyo ? suyo.Name + ': sus favoritos se quedan' : 'Nadie', function () {
                ventana('Quién puede salvarlas', function (caja, hecho) {
                    caja.appendChild(el('p', 'vidazmo-hoja-texto', 'Si marca una como favorita, deja de avisarse. El programa que borra tiene que respetar la misma cuenta.'));
                    var l = el('div', 'vidazmo-ajustes-grupo');
                    caja.appendChild(l);
                    usuarios.forEach(function (u) { fila(l, cara(u), u.Name, '', function () { hecho(u.Id); }); });
                    fila(l, 'block', 'Nadie', '', function () { hecho(NADIE); });
                    var no = boton('vidazmo-papelera-boton', function () { window.vidazmoCapas.cerrar(); });
                    no.textContent = 'Cancelar';
                    caja.appendChild(el('div', 'vidazmo-ajustes-botones')).appendChild(no);
                }).then(function (v) { return guardar({ SeVaSalva: v }); }).catch(function (e) { falloDe(cuerpo, e); });
            });
        }

        function cargar() {
            return Promise.all([traer(ruta), traer('Users'), traer('Vidazmo/SeVa/Estado')]).then(function (r) {
                if (cuerpo.isConnected) pintar(r[0], r[1], r[2]);
                if (window.vidazmoFilas) window.vidazmoFilas.alDia();
            });
        }
        cuerpo.appendChild(el('p', 'vidazmo-papelera-texto', 'Cargando…'));
        cargar().catch(function (e) { fallo(cuerpo, e, 'No se han podido cargar los ajustes.'); });
    }

    function ajustesMover() {
        var cuerpo = pantalla('Mover películas y series');

        function guardar(a, cambios) {
            return mandar('Vidazmo/Mover/Ajustes', Object.assign({ activo: a.activo, nombre: a.nombre }, cambios)).then(mirarMover);
        }

        function pintar(a) {
            cuerpo.textContent = '';
            var g = grupo(cuerpo);
            interruptor(g, 'Poder mover a otra carpeta', 'Solo administradores. Lo mueven Radarr y Sonarr', a.activo, function (si) {
                return guardar(a, { activo: si }).then(function () { a.activo = si; });
            }, cuerpo);
            fila(g, 'edit', 'Nombre del botón rápido', a.nombre || 'El de la carpeta', function () {
                pedir('Nombre del botón rápido', 'El botón dirá «Mover a…» y este nombre. Vacío: el de la carpeta.', [{ nombre: 'nombre', etiqueta: 'Nombre', valor: a.nombre }], 'Guardar', function (v) {
                    return v.nombre.length > 40 ? 'Es demasiado largo.' : '';
                }).then(function (v) { return guardar(a, v).then(cargar); }).catch(function (e) { falloDe(cuerpo, e); });
            });

            [['radarr', 'Radarr', 'Películas'], ['sonarr', 'Sonarr', 'Series']].forEach(function (x) {
                var s = a[x[0]];
                var d = grupo(cuerpo, x[2] + ' (' + x[1] + ')');
                fila(d, 'dns', 'Dirección y clave', s.error || (s.url ? 'Conectado: ' + s.url : 'Sin poner'), function () {
                    pedir(x[1], 'La clave está en ' + x[1] + ', en Settings > General > API Key.', [
                        { nombre: 'url', etiqueta: 'Dirección', valor: s.url },
                        { nombre: 'clave', etiqueta: s.tieneClave ? 'Clave (vacío: la que ya hay)' : 'Clave' }
                    ], 'Guardar', function (v) {
                        if (v.url && !/^https?:\/\/./.test(v.url)) return 'La dirección empieza por http:// o https://';
                        return v.url && !v.clave && !(s.tieneClave && v.url.replace(/\/+$/, '') === s.url) ? 'Pon también la clave.' : '';
                    }).then(function (v) {
                        var cambios = {};
                        cambios[x[0]] = { url: v.url, clave: v.clave || null };
                        return guardar(a, cambios).then(cargar);
                    }).catch(function (e) { falloDe(cuerpo, e); });
                });
                if (!s.carpetas.length) return;
                fila(d, 'folder', 'Carpeta del botón rápido', s.carpeta || 'Ninguna: no sale ese botón', function () {
                    elegirCarpeta('Carpeta del botón rápido', s.carpetas, '', 'No sale ese botón').then(function (r) {
                        var cambios = {};
                        cambios[x[0]] = { carpeta: r };
                        return guardar(a, cambios).then(cargar);
                    }).catch(function (e) { falloDe(cuerpo, e); });
                });
                if (x[0] !== 'sonarr' || !s.carpeta) return;
                fila(d, 'folder', 'Carpeta para el anime', s.carpetaAnime || 'Ninguna: va con las demás series', function () {
                    elegirCarpeta('Carpeta para el anime', s.carpetas, '', 'Va con las demás series').then(function (r) {
                        return guardar(a, { sonarr: { carpetaAnime: r } }).then(cargar);
                    }).catch(function (e) { falloDe(cuerpo, e); });
                });
            });
        }

        function cargar() {
            return traer('Vidazmo/Mover/Ajustes').then(function (a) { if (cuerpo.isConnected) pintar(a); });
        }
        cuerpo.appendChild(el('p', 'vidazmo-papelera-texto', 'Cargando…'));
        cargar().catch(function (e) { fallo(cuerpo, e, 'No se han podido cargar los ajustes.'); });
    }

    function ajustesSolicitudes() {
        var cuerpo = pantalla('Solicitudes (Seerr)');

        function guardar(a, cambios) {
            var envio = Object.assign({
                activo: a.activo,
                url: a.url,
                clave: null,
                cuentasRecomendaciones: a.cuentasRecomendaciones,
                secretoWebhook: null,
                minutosEsperaPeliculas: a.minutosEsperaPeliculas
            }, cambios);
            return mandar('Vidazmo/Solicitudes/Ajustes', envio).then(function () {
                if (window.vidazmoSolicitudes) return window.vidazmoSolicitudes.refrescar();
            });
        }

        function pintar(a) {
            cuerpo.textContent = '';
            var g = grupo(cuerpo);
            interruptor(g, 'Solicitudes propias', 'Sustituye las solicitudes de Jellyfin Enhanced por la pantalla de Vidazmo', a.activo, function (si) {
                return guardar(a, { activo: si }).then(function () { a.activo = si; });
            }, cuerpo);

            var d = grupo(cuerpo, 'Conexión con Seerr');
            fila(d, 'dns', 'Dirección y clave de Seerr', a.error || (a.conectado ? 'Conectado: ' + a.url : a.url || 'Sin poner'), function () {
                pedir('Seerr', 'La clave está en Seerr, en Settings > General > API Key.', [
                    { nombre: 'url', etiqueta: 'Dirección (ej. http://172.17.0.1:5055)', valor: a.url },
                    { nombre: 'clave', etiqueta: a.tieneClave ? 'Clave API (vacío: la que ya hay)' : 'Clave API' }
                ], 'Guardar', function (v) {
                    if (v.url && !/^https?:\/\/./.test(v.url)) return 'La dirección empieza por http:// o https://';
                    return v.url && !v.clave && !(a.tieneClave && v.url.replace(/\/+$/, '') === a.url) ? 'Pon también la clave.' : '';
                }).then(function (v) {
                    return guardar(a, { url: v.url, clave: v.clave || null }).then(cargar);
                }).catch(function (e) { falloDe(cuerpo, e); });
            });

            var o = grupo(cuerpo, 'Filtros y avisos al móvil');
            fila(o, 'group', 'Cuentas de recomendaciones', a.cuentasRecomendaciones || 'Ninguna (todas saldrán en Usuarios)', function () {
                pedir('Cuentas de recomendaciones', 'Nombres separados por comas. Sus solicitudes se filtran aparte de los usuarios normales.', [
                    { nombre: 'cuentas', etiqueta: 'Cuentas', valor: a.cuentasRecomendaciones }
                ], 'Guardar', function () { return ''; }).then(function (v) {
                    return guardar(a, { cuentasRecomendaciones: v.cuentas }).then(cargar);
                }).catch(function (e) { falloDe(cuerpo, e); });
            });

            fila(o, 'schedule', 'Espera en películas pendientes', a.minutosEsperaPeliculas + ' min antes de avisar (series, 4K y recomendaciones al instante)', function () {
                pedir('Espera en películas pendientes', 'Minutos antes de avisar al móvil de una película normal pendiente (0 a 120). Sirve para no avisar si un script las autoaprueba.', [
                    { nombre: 'min', etiqueta: 'Minutos', valor: String(a.minutosEsperaPeliculas) }
                ], 'Guardar', function (v) {
                    var n = parseInt(v.min, 10);
                    return isNaN(n) || n < 0 || n > 120 ? 'Escribe un número entre 0 y 120.' : '';
                }).then(function (v) {
                    return guardar(a, { minutosEsperaPeliculas: parseInt(v.min, 10) }).then(cargar);
                }).catch(function (e) { falloDe(cuerpo, e); });
            });

            fila(o, 'vpn_key', 'Secreto del webhook', a.tieneSecreto ? 'Configurado (cabecera X-Vidazmo-Secret en /Vidazmo/Solicitudes/Webhook)' : 'Sin poner (webhook apagado)', function () {
                pedir('Secreto del webhook', 'En Seerr > Notifications > Webhook, apunta a /Vidazmo/Solicitudes/Webhook con la cabecera X-Vidazmo-Secret. Deja vacío para apagar el webhook.', [
                    { nombre: 'sec', etiqueta: a.tieneSecreto ? 'Secreto nuevo (vacío: borrar)' : 'Secreto' }
                ], 'Guardar', function () { return ''; }).then(function (v) {
                    return guardar(a, { secretoWebhook: v.sec }).then(cargar);
                }).catch(function (e) { falloDe(cuerpo, e); });
            });
        }

        function cargar() {
            return traer('Vidazmo/Solicitudes/Ajustes').then(function (a) { if (cuerpo.isConnected) pintar(a); });
        }
        cuerpo.appendChild(el('p', 'vidazmo-papelera-texto', 'Cargando…'));
        cargar().catch(function (e) { fallo(cuerpo, e, 'No se han podido cargar los ajustes.'); });
    }

    /* Los botones, en los 3 puntos de una película o serie. El menú es de Jellyfin y no dice de qué título es: se apunta al tocar */
    var mueve = null;
    var tocado = null;
    function mirarMover() {
        return traer('Vidazmo/Mover').then(function (m) { mueve = m; }, function () { mueve = null; });
    }

    function apuntar(e) {
        mirar();
        if (!mueve || !e.target.closest || e.target.closest('.actionSheet')) return;
        var id;
        var tipo;
        if (e.target.closest('.btnMoreCommands')) {
            id = (/^#\/details.*[?&]id=([^&]+)/.exec(location.hash) || [])[1];
            tipo = id && api().getItem(api().getCurrentUserId(), id).then(function (x) { return x.Type; });
        } else {
            var carta = e.target.closest('[data-id][data-type]');
            id = carta && carta.getAttribute('data-id');
            tipo = carta && Promise.resolve(carta.getAttribute('data-type'));
        }
        tocado = id ? { id: id, tipo: tipo, cuando: Date.now() } : null;
    }

    function cambiarMenu() {
        if (!tocado || !mueve || !jefe.es) return;
        var modelo = document.querySelector('.actionSheet [data-id="addtoplaylist"]');
        if (!modelo) return;
        var yo = tocado;
        tocado = null;
        if (Date.now() - yo.cuando > 10000) return;
        yo.tipo.then(function (tipo) {
            var s = tipo === 'Movie' ? mueve.radarr : tipo === 'Series' ? mueve.sonarr : null;
            if (!s || !s.hay || !modelo.isConnected) return;
            var menu = modelo.closest('.actionSheet');
            var coleccion = menu.querySelector('[data-id="addtocollection"]');
            var primero = coleccion || modelo;
            function poner(texto, dibujo, accion) {
                var b = modelo.cloneNode(true);
                b.removeAttribute('data-id'); // sin él, para Jellyfin es cerrar el menú sin elegir
                b.querySelector('.material-icons').classList.replace('playlist_add', dibujo);
                b.querySelector('.actionSheetItemText').textContent = texto;
                b.addEventListener('click', function () {
                    menu.addEventListener('close', function () { setTimeout(accion, 0); });
                });
                primero.before(b);
                return b;
            }
            var uno = s.carpeta && poner('Mover a ' + s.nombre, 'drive_file_move', function () { mover(yo.id); });
            var otro = poner('Mover a otra carpeta', 'folder_open', function () {
                traer('Vidazmo/Mover/' + yo.id).then(function (o) {
                    return elegirCarpeta('Mover «' + o.titulo + '»', o.carpetas, o.actual).then(function (c) { mover(yo.id, c); });
                }).catch(noMueve);
            });
            // Lista y colección están en los 3 puntos de la biblioteca (bibliotecas.js). Si eso no está, aquí se quedan
            if (!window.vidazmoVarias) return;
            var elegido = document.activeElement === primero;
            modelo.remove();
            if (coleccion) coleccion.remove();
            if (elegido) (uno || otro).focus({ preventScroll: true });
        }).catch(function (e) { console.debug('Vidazmo', e); });
    }

    /* Sin carpeta, el servidor la manda a la del botón rápido (el anime, a la suya) */
    function mover(id, carpeta) {
        mandar('Vidazmo/Mover/' + id, { carpeta: carpeta }).then(function (r) { return r.json ? r.json() : r; }).then(function (r) {
            window.Dashboard.alert('Moviendo «' + r.titulo + '» a ' + r.carpeta + '. Puede tardar varios minutos.');
        }).catch(noMueve);
    }

    function noMueve(e) {
        if (e === 'cancelado') return;
        motivo(e).then(function (m) {
            window.Dashboard.alert({ title: 'No se ha movido', message: m || 'El servidor no responde. Mira la conexión y prueba otra vez.' });
        });
    }

    document.addEventListener('click', apuntar, true);
    document.addEventListener('contextmenu', apuntar, true);
    document.addEventListener('DOMContentLoaded', function () {
        new MutationObserver(cambiarMenu).observe(document.body, { childList: true, subtree: true });
    });

    /* ---- Pantalla principal ---- */
    /* Cierra todas las pantallas y va a otra página */
    function salir(ruta) {
        var abiertas = document.querySelectorAll('.vidazmo-ajustes').length;
        (function una() {
            window.vidazmoCapas.cerrar(function () { if (--abiertas > 0) una(); else location.hash = ruta; });
        })();
    }

    function abrir() {
        var cuerpo = pantalla('Administrador');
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
                ['CalidadEnTele', 'Calidad automática en la tele', 'Al enviar con Chromecast y en Vidazmo TV'],
                ['IdiomaPorSerie', 'Recordar el audio de cada serie', 'El que elijas a mano vale para los demás capítulos. Sin tu idioma, empieza en versión original'],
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

        var t = grupo(cuerpo, 'Películas y series');
        fila(t, 'search', 'Buscar películas y series nuevas', 'Repasa todas las bibliotecas', function () {
            mandar('Library/Refresh').then(function () { cuerpo.avisar('Buscando. Lo nuevo irá saliendo en el inicio.'); cuerpo.parentNode.scrollTop = 0; })
                .catch(function (e) { fallo(cuerpo, e, 'No se ha podido empezar a buscar.'); });
        });
        if (window.vidazmoPapelera && window.vidazmoPapelera.puede()) {
            fila(t, 'delete', 'Papelera', 'Recupera lo que se ha borrado', window.vidazmoPapelera.abrir).appendChild(icono('chevron_right'));
        }
        fila(t, 'drive_file_move', 'Mover a otra carpeta', 'Conectar con Radarr y Sonarr', ajustesMover).appendChild(icono('chevron_right'));
        fila(t, 'movie_filter', 'Solicitudes', 'Pedir y aprobar películas y series con Seerr', ajustesSolicitudes).appendChild(icono('chevron_right'));
        fila(t, 'wallpaper', 'Imágenes de la portada', 'El fondo de carteles de la entrada', ajustesPortada).appendChild(icono('chevron_right'));
        fila(t, 'event_busy', 'Se va pronto', 'Avisar de lo que se va a borrar', ajustesSeVa).appendChild(icono('chevron_right'));
        fila(t, 'edit', 'Corregir títulos y portadas', 'Administrador de metadatos de Jellyfin', function () { salir('#/metadata'); })
            .appendChild(icono('chevron_right'));

        var s = grupo(cuerpo, 'Servidor');
        if (window.vidazmoComprobar) fila(s, 'sync', 'Comprobar actualizaciones', '', window.vidazmoComprobar);
        fila(s, 'restart_alt', 'Reiniciar el servidor', 'Por seguridad, solo desde casa o por Tailscale', function () {
            traer('Sessions').catch(function () { return []; }).then(function (l) {
                var viendo = l.filter(function (x) { return x.NowPlayingItem; }).map(function (x) { return x.UserName; })
                    .filter(function (n, i, t) { return n && t.indexOf(n) === i; });
                return confirmar('¿Reiniciar el servidor?', viendo.length
                    ? 'Ahora mismo hay alguien viendo algo y se le cortará: ' + viendo.join(', ') + '.'
                    : 'Ahora no hay nadie viendo nada. Tarda menos de un minuto.', 'Reiniciar', viendo.length > 0);
            }).then(function () { return mandar('System/Restart'); }).catch(function (e) {
                if (e !== 'cancelado') fallo(cuerpo, e, e && e.status === 403
                    ? 'Por seguridad, solo se puede reiniciar desde casa o conectado por Tailscale.' : 'No se ha podido reiniciar.');
            });
        });
        fila(s, 'dashboard', 'Panel de control completo', 'Todo lo demás: bibliotecas, complementos, registros…', function () { salir('#/dashboard'); })
            .appendChild(icono('chevron_right'));
    }

    /* ---- Quién es administrador ---- */
    function mirar() {
        var a = api();
        var id = a && a.accessToken() && a.getCurrentUserId();
        if (!id || jefe.id === id) return;
        jefe = { id: id, es: false };
        mueve = null;
        a.getCurrentUser().then(function (u) {
            if (jefe.id !== id) return;
            jefe.es = !!(u.Policy && u.Policy.IsAdministrator);
            if (jefe.es) mirarMover();
            document.dispatchEvent(new Event('vidazmo-jefe'));
        }).catch(function () { jefe = { id: '', es: false }; });
    }

    // para perfil.js, ajustes.js y ficha.js
    window.vidazmoAdministrar = {
        confirmar: confirmar,
        abrir: abrir,
        es: function () { mirar(); return jefe.es && jefe.id === api().getCurrentUserId(); }
    };
})();
