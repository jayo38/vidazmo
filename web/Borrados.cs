using System.Globalization;
using Jellyfin.Data;
using Jellyfin.Database.Implementations.Entities;
using MediaBrowser.Controller.Entities;
using MediaBrowser.Controller.Entities.Movies;
using MediaBrowser.Controller.Entities.TV;
using MediaBrowser.Controller.Library;
using MediaBrowser.Controller.Session;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Http;
using Microsoft.AspNetCore.Mvc;
using Microsoft.AspNetCore.Mvc.Controllers;
using Microsoft.AspNetCore.Mvc.Filters;
using Microsoft.Extensions.Hosting;
using Microsoft.Extensions.Logging;

namespace Vidazmo.Web;

/// <summary>Una película o serie que alguien ha borrado y todavía se puede ver.</summary>
public class Marca
{
    public Guid Id { get; set; }

    /// <summary>Último día que se puede ver: 2027-01-09.</summary>
    public string Fecha { get; set; } = string.Empty;
}

/// <summary>Borrar con aviso: lo que se borra sigue unos días en «Se va pronto» y después se borra solo, como lo haría Jellyfin.</summary>
public sealed class Borrados(ILibraryManager biblioteca, ISessionManager sesiones, ILogger<Borrados> logger) : BackgroundService
{
    /// <summary>Para todo lo que cambia las marcas, también guardar los ajustes enteros desde otra pantalla.</summary>
    public static readonly Lock Cerrojo = new();

    public static int Dias => Math.Clamp(Complemento.Instancia!.Configuration.SeVaDias, 0, 90);

    public static Dictionary<Guid, DateOnly> Fechas()
    {
        var fechas = new Dictionary<Guid, DateOnly>();
        foreach (var m in Complemento.Instancia!.Configuration.SeVaMarcas)
        {
            if (DateOnly.TryParseExact(m.Fecha, "yyyy-MM-dd", CultureInfo.InvariantCulture, DateTimeStyles.None, out var fecha))
            {
                fechas[m.Id] = fecha;
            }
        }

        return fechas;
    }

    /// <summary>Si ya estaba marcada, se queda con su fecha.</summary>
    public static string Marcar(Guid id)
    {
        lock (Cerrojo)
        {
            var ajustes = Complemento.Instancia!.Configuration;
            if (ajustes.SeVaMarcas.FirstOrDefault(m => m.Id == id) is { } antes)
            {
                return antes.Fecha;
            }

            var fecha = DateOnly.FromDateTime(DateTime.Today).AddDays(Dias).ToString("yyyy-MM-dd", CultureInfo.InvariantCulture);
            ajustes.SeVaMarcas = [.. ajustes.SeVaMarcas, new Marca { Id = id, Fecha = fecha }];
            Complemento.Instancia.SaveConfiguration();
            return fecha;
        }
    }

    public static bool Quitar(Guid id)
    {
        lock (Cerrojo)
        {
            var ajustes = Complemento.Instancia!.Configuration;
            var quedan = ajustes.SeVaMarcas.Where(m => m.Id != id).ToArray();
            if (quedan.Length == ajustes.SeVaMarcas.Length)
            {
                return false;
            }

            ajustes.SeVaMarcas = quedan;
            Complemento.Instancia.SaveConfiguration();
            return true;
        }
    }

    /// <summary>Igual que el botón de borrar de Jellyfin. Si falla, la marca se queda.</summary>
    public void Borrar(BaseItem item)
    {
        biblioteca.DeleteItem(item, new DeleteOptions { DeleteFileLocation = true }, true);
        Quitar(item.Id);
        logger.LogInformation("Vidazmo: {Titulo} se ha borrado después del aviso", item.Name);
    }

    /// <summary>Borra lo que ya ha cumplido su último día.</summary>
    public void Pasada()
    {
        var hoy = DateOnly.FromDateTime(DateTime.Today);
        foreach (var id in Fechas().Where(f => f.Value < hoy).Select(f => f.Key))
        {
            try
            {
                var item = biblioteca.GetItemById(id);
                if (item is null)
                {
                    Quitar(id);
                }
                else if (!File.Exists(item.Path) && !Directory.Exists(item.Path))
                {
                    logger.LogWarning("Vidazmo: {Titulo} no se borra todavía, su disco no está", item.Name);
                }
                else if (!sesiones.Sessions.Any(s => s.NowPlayingItem is { } x && (x.Id == id || x.SeriesId == id)) && Fechas().ContainsKey(id))
                {
                    Borrar(item);
                }
            }
            catch (Exception e)
            {
                // Todas: un fallo sin recoger en segundo plano pararía Jellyfin entero
                logger.LogError(e, "Vidazmo: no se ha podido borrar {Id}. Se prueba otra vez en un rato", id);
            }
        }
    }

    protected override async Task ExecuteAsync(CancellationToken stoppingToken)
    {
        using var reloj = new PeriodicTimer(TimeSpan.FromMinutes(20));
        while (await reloj.WaitForNextTickAsync(stoppingToken).ConfigureAwait(false))
        {
            Pasada();
        }
    }
}

/// <summary>Borrar una película o serie entera, desde cualquier app, solo la marca. Lo demás (capítulos, música, programas con clave de API) se borra como siempre.</summary>
public sealed class FiltroBorrar(IUserManager usuarios, ILibraryManager biblioteca) : IAsyncActionFilter
{
    public Task OnActionExecutionAsync(ActionExecutingContext context, ActionExecutionDelegate next)
    {
        if (context.ActionDescriptor is not ControllerActionDescriptor { ControllerName: "Library", ActionName: "DeleteItem" or "DeleteItems" }
            || Borrados.Dias == 0
            || BorradasController.Quien(context.HttpContext, usuarios) is not { } usuario)
        {
            return next();
        }

        var una = context.ActionArguments.TryGetValue("itemId", out var i) && i is Guid;
        var ids = una ? [(Guid)i!] : context.ActionArguments.TryGetValue("ids", out var v) && v is Guid[] varias ? varias : [];
        var resto = new List<Guid>();
        foreach (var id in ids)
        {
            if (biblioteca.GetItemById<BaseItem>(id, usuario) is { } item && item is Movie or Series && item.CanDelete(usuario))
            {
                context.HttpContext.Response.Headers["X-Vidazmo-SeVa"] = Borrados.Marcar(id);
            }
            else
            {
                resto.Add(id);
            }
        }

        if (resto.Count == ids.Length)
        {
            return next();
        }

        if (resto.Count == 0)
        {
            context.Result = new NoContentResult();
            return Task.CompletedTask;
        }

        context.ActionArguments["ids"] = resto.ToArray();
        return next();
    }
}

/// <summary>Lo borrado que aún se puede ver, para la Papelera. Cada uno ve y decide solo sobre lo que podría borrar.</summary>
[ApiController]
[Authorize]
[Route("Vidazmo/Borradas")]
public class BorradasController(IUserManager usuarios, ILibraryManager biblioteca, Borrados borrados, ILogger<BorradasController> logger) : ControllerBase
{
    // Las claves de API no llevan usuario: se quedan fuera
    public static User? Quien(HttpContext contexto, IUserManager usuarios)
        => Guid.TryParse(contexto.User.FindFirst("Jellyfin-UserId")?.Value, out var id) && id != Guid.Empty ? usuarios.GetUserById(id) : null;

    [HttpGet]
    public IActionResult Lista()
    {
        if (Quien(HttpContext, usuarios) is not { } usuario)
        {
            return Forbid();
        }

        Response.Headers.CacheControl = "no-store";
        var lista = Borrados.Fechas().OrderBy(f => f.Value)
            .Select(f => (Item: Suya(f.Key, usuario), Fecha: f.Value))
            .Where(x => x.Item is not null)
            .Select(x => new { id = x.Item!.Id.ToString("N"), nombre = x.Item.Name, serie = x.Item is Series, fecha = x.Fecha.ToString("yyyy-MM-dd", CultureInfo.InvariantCulture) });
        return Ok(new { dias = Borrados.Dias, lista });
    }

    [HttpPost("{id:guid}/Restaurar")]
    public IActionResult Restaurar(Guid id) => Hacer(id, _ => Borrados.Quitar(id));

    /// <summary>Sin esperar a su fecha.</summary>
    [HttpPost("{id:guid}/Borrar")]
    public IActionResult Borrar(Guid id) => Hacer(id, borrados.Borrar);

    private IActionResult Hacer(Guid id, Action<BaseItem> cosa)
    {
        if (Quien(HttpContext, usuarios) is not { } usuario)
        {
            return Forbid();
        }

        if (!Borrados.Fechas().ContainsKey(id) || Suya(id, usuario) is not { } item)
        {
            return Error(StatusCodes.Status404NotFound, "Ya no está en la lista");
        }

        try
        {
            cosa(item);
            return NoContent();
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            logger.LogError(e, "Vidazmo: no se ha podido borrar {Titulo}", item.Name);
            return Error(StatusCodes.Status500InternalServerError, "No se ha podido borrar. Mira si el disco está conectado");
        }
    }

    private BaseItem? Suya(Guid id, User usuario)
        => biblioteca.GetItemById<BaseItem>(id, usuario) is { } item && item.CanDelete(usuario) ? item : null;

    private static ObjectResult Error(int codigo, string texto)
        => new(new Dictionary<string, string> { ["error"] = texto }) { StatusCode = codigo };
}
