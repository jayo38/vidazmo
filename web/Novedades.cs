using MediaBrowser.Controller.Library;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Mvc;
using Microsoft.Extensions.Hosting;

namespace Vidazmo.Web;

/// <summary>Busca películas y capítulos nuevos cuando alguien desliza en el inicio. Una búsqueda a la vez para todos.</summary>
public sealed class Novedades(ILibraryManager biblioteca) : IHostedService
{
    // Recorrer las carpetas cuesta disco: por mucho que se deslice, no más de una por minuto
    private static readonly TimeSpan Cada = TimeSpan.FromMinutes(1);

    // Lo que puede tardar Jellyfin en empezar desde que se le pide
    private static readonly TimeSpan Arranque = TimeSpan.FromSeconds(4);

    private readonly Lock _cerrojo = new();
    private DateTime _pedida = DateTime.MinValue;
    private int _cambios;

    /// <summary>Gets cuántas cosas han entrado o salido desde que arrancó el servidor.</summary>
    public int Cambios => Volatile.Read(ref _cambios);

    public bool Buscando
    {
        get
        {
            lock (_cerrojo)
            {
                return biblioteca.IsScanRunning || DateTime.UtcNow - _pedida < Arranque;
            }
        }
    }

    public void Buscar()
    {
        lock (_cerrojo)
        {
            if (biblioteca.IsScanRunning || DateTime.UtcNow - _pedida < Cada)
            {
                return;
            }

            _pedida = DateTime.UtcNow;
        }

        biblioteca.QueueLibraryScan();
    }

    public Task StartAsync(CancellationToken cancellationToken)
    {
        biblioteca.ItemAdded += Cambia;
        biblioteca.ItemRemoved += Cambia;
        return Task.CompletedTask;
    }

    public Task StopAsync(CancellationToken cancellationToken)
    {
        biblioteca.ItemAdded -= Cambia;
        biblioteca.ItemRemoved -= Cambia;
        return Task.CompletedTask;
    }

    private void Cambia(object? sender, ItemChangeEventArgs e) => Interlocked.Increment(ref _cambios);
}

/// <summary>Para cualquiera con sesión iniciada: solo dice si se está buscando y cuántos cambios van, nunca qué son.</summary>
[ApiController]
[Authorize]
[Route("Vidazmo/Novedades")]
public class NovedadesController(Novedades novedades) : ControllerBase
{
    [HttpGet]
    public IActionResult Mirar() => Ok(new { buscando = novedades.Buscando, cambios = novedades.Cambios });

    [HttpPost]
    public IActionResult Buscar()
    {
        var antes = novedades.Cambios;
        novedades.Buscar();
        return Ok(new { buscando = novedades.Buscando, cambios = antes });
    }
}
