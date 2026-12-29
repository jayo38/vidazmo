/* Usuarios sin foto: un círculo de color con su inicial, como en WhatsApp o Gmail. Es solo un dibujo: no se sube nada a la cuenta. */
(function () {
    'use strict';
    // Todos se leen bien con la letra en blanco. Primero los que menos se parecen: el servidor (Colores.cs) los reparte en este orden, sin repetir
    var COLORES = ['#1565c0', '#bf360c', '#2e7d32', '#7b1fa2', '#c2185b', '#00738a', '#a1580a', '#303f9f', '#c62828', '#5d4037', '#00796b', '#512da8'];
    var GUARDADOS = 'vidazmo-colores';
    var yo = {};
    var sabidos = {};
    var pedidos = {};
    var esperan = [];
    var saliendo = null;
    try { sabidos = JSON.parse(localStorage.getItem(GUARDADOS)) || {}; } catch (e) { /* se piden otra vez */ }

    /* De quién es cada color, en una sola pregunta por pantalla */
    function preguntar(id) {
        if (pedidos[id]) return;
        pedidos[id] = 'espera';
        if (saliendo) return;
        saliendo = setTimeout(function () {
            saliendo = null;
            var a = window.ApiClient;
            var ids = Object.keys(pedidos).filter(function (i) { return pedidos[i] === 'espera'; });
            Promise.resolve().then(function () {
                return fetch(a.getUrl('Vidazmo/Colores', { ids: ids.join(',') }));
            }).then(function (r) { return r.ok ? r.json() : {}; }).catch(function () { return {}; }).then(function (r) {
                ids.forEach(function (i) {
                    pedidos[i] = 'visto';
                    if (typeof r[i] === 'number') sabidos[i] = r[i];
                });
                try { localStorage.setItem(GUARDADOS, JSON.stringify(sabidos)); } catch (e) { /* sin sitio */ }
                esperan.splice(0).forEach(function (x) { poner(x[0], x[1], x[2]); });
            });
        }, 30);
    }

    function poner(e, nombre, id) {
        nombre = (nombre || '').trim();
        if (!e || !nombre) return;
        var letra = Array.from(nombre)[0].toLocaleUpperCase();
        var color;
        id = (id || '').replace(/-/g, '').toLowerCase();
        if (id && id in sabidos) color = COLORES[sabidos[id] % COLORES.length];
        else if (id && pedidos[id] !== 'visto') {
            color = '#3a3a48'; // un momento, hasta que conteste el servidor
            esperan.push([e, nombre, id]);
            preguntar(id);
        } else {
            var n = 7;
            Array.from(nombre.toLowerCase()).forEach(function (c) { n = (n * 31 + c.codePointAt(0)) >>> 0; });
            color = COLORES[n % COLORES.length];
        }
        if (e.getAttribute('data-vidazmo-letra') !== letra) e.setAttribute('data-vidazmo-letra', letra);
        if (e.style.getPropertyValue('--vidazmo-color') !== color) e.style.setProperty('--vidazmo-color', color);
    }

    function actual() {
        var a = window.ApiClient;
        var id = a && a.accessToken() && a.getCurrentUserId();
        if (!id) return '';
        if (yo.id !== id) {
            yo = { id: id, nombre: '' };
            a.getCurrentUser().then(function (u) {
                if (yo.id === id) yo.nombre = u.Name;
                pronto();
            }).catch(function () { yo = {}; });
        }
        return yo.nombre;
    }

    function revisar() {
        // Arriba a la derecha
        document.querySelectorAll('button[aria-controls="app-user-menu"] .MuiAvatar-root, .headerUserButton:not(.headerUserButtonRound)').forEach(function (e) { poner(e, actual(), yo.id); });
        // Panel de control: actividad y dispositivos
        document.querySelectorAll('a[href*="/dashboard/users/"] .MuiAvatar-root').forEach(function (e) {
            var a = e.closest('a');
            poner(e, a.title || a.getAttribute('aria-label'), (/users\/([0-9a-f-]{32,36})/i.exec(a.getAttribute('href')) || [])[1]);
        });
        // Inicio de sesión y lista de usuarios del panel
        document.querySelectorAll('[data-username] .cardImage').forEach(function (e) {
            var u = e.closest('[data-username]');
            poner(e, u.getAttribute('data-username'), u.getAttribute('data-userid'));
        });
        // Perfil
        document.querySelectorAll('#userProfilePage #image').forEach(function (e) {
            var n = e.closest('#userProfilePage').querySelector('.username');
            poner(e, n && n.textContent, (/userId=([0-9a-f-]{32,36})/i.exec(location.hash) || [])[1] || yo.id);
        });
    }

    /* Círculo con la foto o la inicial, para administrar.js, perfil.js y ajustes.js */
    window.vidazmoCara = function (u) {
        var c = document.createElement('span');
        c.className = 'vidazmo-ajustes-cara';
        poner(c, u.Name, u.Id); // también con foto: el color se usa en los fondos
        if (u.PrimaryImageTag) {
            var i = document.createElement('img');
            i.alt = '';
            i.src = window.ApiClient.getUserImageUrl(u.Id, { tag: u.PrimaryImageTag, type: 'Primary', width: 300 });
            c.appendChild(i);
        }
        return c;
    };

    var pendiente = false;
    function pronto() {
        if (pendiente) return;
        pendiente = true;
        setTimeout(function () {
            pendiente = false;
            try { revisar(); } catch (e) { console.debug('Vidazmo', e); }
        }, 60);
    }

    function empezar() {
        new MutationObserver(pronto).observe(document.body, { childList: true, subtree: true });
        pronto();
    }
    if (document.body) empezar(); else document.addEventListener('DOMContentLoaded', empezar);
})();
