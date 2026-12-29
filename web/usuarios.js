/* Usuarios sin foto: un círculo de color con su inicial, como en WhatsApp o Gmail. Es solo un dibujo: no se sube nada a la cuenta. */
(function () {
    'use strict';
    // Todos se leen bien con la letra en blanco
    var COLORES = ['#c2185b', '#7b1fa2', '#512da8', '#303f9f', '#1565c0', '#00738a', '#00796b', '#2e7d32', '#a1580a', '#bf360c', '#c62828', '#5d4037'];
    var yo = {};

    function poner(e, nombre) {
        nombre = (nombre || '').trim();
        if (!e || !nombre) return;
        var letra = Array.from(nombre)[0].toLocaleUpperCase();
        var n = 7;
        Array.from(nombre.toLowerCase()).forEach(function (c) { n = (n * 31 + c.codePointAt(0)) >>> 0; });
        var color = COLORES[n % COLORES.length];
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
        document.querySelectorAll('button[aria-controls="app-user-menu"] .MuiAvatar-root, .headerUserButton:not(.headerUserButtonRound)').forEach(function (e) { poner(e, actual()); });
        // Panel de control: actividad y dispositivos
        document.querySelectorAll('a[href*="/dashboard/users/"] .MuiAvatar-root').forEach(function (e) {
            var a = e.closest('a');
            poner(e, a.title || a.getAttribute('aria-label'));
        });
        // Inicio de sesión y lista de usuarios del panel
        document.querySelectorAll('[data-username] .cardImage').forEach(function (e) { poner(e, e.closest('[data-username]').getAttribute('data-username')); });
        // Perfil
        document.querySelectorAll('#userProfilePage #image').forEach(function (e) {
            var n = e.closest('#userProfilePage').querySelector('.username');
            poner(e, n && n.textContent);
        });
    }

    window.vidazmoLetra = poner; // para administrar.js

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
