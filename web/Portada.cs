using Jellyfin.Data.Enums;
using Jellyfin.Database.Implementations.Enums;
using MediaBrowser.Common.Api;
using MediaBrowser.Common.Configuration;
using MediaBrowser.Controller.Drawing;
using MediaBrowser.Controller.Dto;
using MediaBrowser.Controller.Entities;
using MediaBrowser.Controller.Library;
using MediaBrowser.Model.Drawing;
using MediaBrowser.Model.Entities;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Mvc;
using Microsoft.Extensions.Logging;

namespace Vidazmo.Web;

/// <summary>
/// La pared de carteles de la entrada. La ve cualquiera sin contraseña, así que solo lleva las bibliotecas elegidas por un administrador, y de fábrica ninguna.
/// El dibujo es el de Jellyfin; la suya no vale porque mete todas las bibliotecas.
/// </summary>
public class Portada(ILibraryManager biblioteca, IImageEncoder dibujante, IApplicationPaths rutas, ILogger<Portada> logger)
{
    private const int Carteles = 30;
    private const int Ancho = 1280;
    private const int Calidad = 75;

    // El mismo límite que pone Jellyfin en la suya
    private const int EdadMaxima = 13;

    private static readonly TimeSpan Caduca = TimeSpan.FromDays(1);

    private readonly SemaphoreSlim _uno = new(1);
    private DateTime _intento;

    private string Archivo => Path.Combine(Complemento.Instancia!.DataFolderPath, "portada.jpg");

    /// <summary>La imagen, o null si no hay. La de más de un día se cambia por otra, sin hacer esperar.</summary>
    public string? Mirar()
    {
        if (Complemento.Instancia!.Configuration.PortadaBibliotecas.Length == 0 || !File.Exists(Archivo))
        {
            return null;
        }

        // Aunque falle, un intento al día: esto lo puede pedir cualquiera
        if (DateTime.UtcNow - File.GetLastWriteTimeUtc(Archivo) > Caduca && DateTime.UtcNow - _intento > Caduca)
        {
            _intento = DateTime.UtcNow;
            _ = Task.Run(Hacer);
        }

        return Archivo;
    }

    /// <summary>La hace de nuevo con las bibliotecas elegidas. Si no hay con qué, borra la que hubiera. Dice si queda imagen.</summary>
    public async Task<bool> Hacer()
    {
        await _uno.WaitAsync().ConfigureAwait(false);
        try
        {
            var elegidas = Complemento.Instancia!.Configuration.PortadaBibliotecas;
            var carteles = Imagenes(elegidas, ImageType.Primary);
            var anchas = Imagenes(elegidas, ImageType.Thumb);
            if (anchas.Count == 0)
            {
                anchas = Imagenes(elegidas, ImageType.Backdrop);
            }

            if (carteles.Count == 0)
            {
                File.Delete(Archivo);
                return false;
            }

            Directory.CreateDirectory(Path.GetDirectoryName(Archivo)!);

            // Jellyfin siempre la deja en su sitio: la suya se aparta y se devuelve
            var suya = Path.Combine(rutas.DataPath, "splashscreen.png");
            var aparte = suya + ".vidazmo";
            var habia = File.Exists(suya);
            if (habia)
            {
                File.Move(suya, aparte, true);
            }

            try
            {
                dibujante.CreateSplashscreen(carteles, anchas.Count > 0 ? anchas : carteles);
                var nueva = Archivo + ".nueva.jpg";
                dibujante.EncodeImage(suya, File.GetLastWriteTimeUtc(suya), nueva, false, null, Calidad, new ImageProcessingOptions { Width = Ancho, Quality = Calidad }, ImageFormat.Jpg);
                File.Move(nueva, Archivo, true);
            }
            finally
            {
                File.Delete(suya);
                if (habia)
                {
                    File.Move(aparte, suya, true);
                }
            }

            return true;
        }
#pragma warning disable CA1031 // Es un adorno: si falla, la entrada sigue con el fondo liso
        catch (Exception e)
#pragma warning restore CA1031
        {
            logger.LogWarning(e, "Vidazmo: no se ha podido hacer la imagen de la portada");

            // La anterior puede llevar una biblioteca que se acaba de quitar
            File.Delete(Archivo);
            return false;
        }
        finally
        {
            _uno.Release();
        }
    }

    private List<string> Imagenes(Guid[] elegidas, ImageType tipo)
        => elegidas
            .SelectMany(id => biblioteca.GetItemById(id) is null ? [] : biblioteca.GetItemList(new InternalItemsQuery
            {
                ParentId = id,
                Recursive = true,
                CollapseBoxSetItems = false,
                DtoOptions = new DtoOptions(false),
                ImageTypes = [tipo],
                Limit = Carteles,
                MaxParentalRating = new(EdadMaxima, null),
                OrderBy = [(ItemSortBy.Random, SortOrder.Ascending)],
                IncludeItemTypes = [BaseItemKind.Movie, BaseItemKind.Series]
            }))
            .Select(x => x.GetImagePath(tipo, 0))
            .Where(r => !string.IsNullOrEmpty(r) && File.Exists(r))
            .OrderBy(_ => Random.Shared.Next())
            .Take(Carteles)
            .ToList();
}

[ApiController]
[Route("Vidazmo/Portada")]
public class PortadaController(Portada portada) : ControllerBase
{
    [HttpGet]
    [AllowAnonymous]
    public IActionResult Ver()
    {
        Response.Headers.CacheControl = "no-cache";
        return portada.Mirar() is { } archivo ? PhysicalFile(archivo, "image/jpeg") : NotFound();
    }

    /// <summary>Elige las bibliotecas y hace la imagen en el momento.</summary>
    [HttpPost]
    [Authorize(Policy = Policies.RequiresElevation)]
    public async Task<IActionResult> Elegir([FromBody] Guid[] bibliotecas)
    {
        var c = Complemento.Instancia!;
        c.Configuration.PortadaBibliotecas = bibliotecas;
        c.SaveConfiguration();
        return Ok(new { hay = await portada.Hacer().ConfigureAwait(false) });
    }
}
