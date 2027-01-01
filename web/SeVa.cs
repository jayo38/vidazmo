using System.Globalization;
using System.Text.Json;
using Jellyfin.Data;
using Jellyfin.Data.Enums;
using Jellyfin.Database.Implementations.Entities;
using Jellyfin.Database.Implementations.Enums;
using MediaBrowser.Controller.Entities;
using MediaBrowser.Controller.Library;
using MediaBrowser.Model.Entities;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Http;
using Microsoft.AspNetCore.Mvc;
using Microsoft.Extensions.Logging;
using Proveedor = MediaBrowser.Model.Entities.MetadataProvider;

namespace Vidazmo.Web;

/// <summary>«Se va pronto»: avisa de las películas que otro programa va a borrar. Lo dice él en un archivo; aquí no se borra nada.</summary>
[ApiController]
[Authorize]
[Route("Vidazmo/SeVa")]
public class SeVaController(IUserManager usuarios, ILibraryManager biblioteca, ILogger<SeVaController> logger) : ControllerBase
{
    private const int Aviso = 14;

    // Si el que borra va con retraso se sigue avisando, pero un archivo olvidado no avisa para siempre
    private const int Retraso = 2;

    private const int TamanoMaximo = 5 * 1024 * 1024;

    /// <summary>Lo que se va en los próximos días, de lo que puede ver quien pregunta. Sin lo que ha salvado la cuenta elegida.</summary>
    [HttpGet]
    public IActionResult Lista()
    {
        if (Quien() is not { } usuario)
        {
            return Forbid();
        }

        Response.Headers.CacheControl = "no-store";
        var ajustes = Complemento.Instancia!.Configuration;
        var (fechas, _) = Leer(ajustes.SeVaArchivo);
        var hoy = DateOnly.FromDateTime(DateTime.Today);
        var pronto = fechas.Where(f => f.Value >= hoy.AddDays(-Retraso) && f.Value <= hoy.AddDays(Aviso)).ToDictionary();
        var salvador = ajustes.SeVaSalva == Guid.Empty ? null : usuarios.GetUserById(ajustes.SeVaSalva);
        if (pronto.Count > 0 && salvador is not null)
        {
            // Por su número y no por la película: puede haber dos copias de la misma
            foreach (var x in Peliculas(salvador, pronto.Keys, true))
            {
                pronto.Remove(Numero(x));
            }
        }

        var lista = pronto.Count == 0 ? [] : Peliculas(usuario, pronto.Keys, null)
            .Where(x => pronto.ContainsKey(Numero(x)))
            .Select(x => new { id = x.Id.ToString("N"), fecha = pronto[Numero(x)].ToString("yyyy-MM-dd", CultureInfo.InvariantCulture) })
            .OrderBy(x => x.fecha, StringComparer.Ordinal)
            .ToArray();
        return Ok(new { lista, salva = salvador is not null && salvador.Id == usuario.Id });
    }

    /// <summary>Para los ajustes: si el archivo se puede leer y cuántas películas trae.</summary>
    [HttpGet("Estado")]
    public IActionResult Estado()
    {
        if (Quien()?.HasPermission(PermissionKind.IsAdministrator) != true)
        {
            return Forbid();
        }

        var (fechas, error) = Leer(Complemento.Instancia!.Configuration.SeVaArchivo);
        return Ok(new { cuantas = fechas.Count, error });
    }

    private User? Quien()
        => Guid.TryParse(User.FindFirst("Jellyfin-UserId")?.Value, out var id) && id != Guid.Empty ? usuarios.GetUserById(id) : null;

    private static int Numero(BaseItem x)
        => int.TryParse(x.GetProviderId(Proveedor.Tmdb), NumberStyles.None, CultureInfo.InvariantCulture, out var n) ? n : 0;

    private IReadOnlyList<BaseItem> Peliculas(User usuario, IEnumerable<int> numeros, bool? favoritas)
        => biblioteca.GetItemList(new InternalItemsQuery(usuario)
        {
            IncludeItemTypes = [BaseItemKind.Movie],
            Recursive = true,
            IsFavorite = favoritas,
            HasAnyProviderIds = new Dictionary<string, string[]>
            {
                [nameof(Proveedor.Tmdb)] = numeros.Select(n => n.ToString(CultureInfo.InvariantCulture)).ToArray()
            }
        });

    /// <summary>[{"tmdbId": 1, "fecha": "2027-03-03"}]. Lo que no se entiende se salta; si falta o está mal entero, no hay nada.</summary>
    private (Dictionary<int, DateOnly> Fechas, string? Error) Leer(string ruta)
    {
        var fechas = new Dictionary<int, DateOnly>();
        if (string.IsNullOrWhiteSpace(ruta))
        {
            return (fechas, null);
        }

        try
        {
            var archivo = new FileInfo(ruta);
            if (!archivo.Exists)
            {
                return (fechas, "No está ese archivo, o Jellyfin no puede verlo");
            }

            if (archivo.Length > TamanoMaximo)
            {
                return (fechas, "El archivo es demasiado grande");
            }

            using var json = JsonDocument.Parse(System.IO.File.ReadAllText(ruta));
            foreach (var x in json.RootElement.EnumerateArray())
            {
                if (x.ValueKind == JsonValueKind.Object
                    && x.TryGetProperty("tmdbId", out var n) && n.ValueKind == JsonValueKind.Number && n.TryGetInt32(out var numero) && numero > 0
                    && x.TryGetProperty("fecha", out var f) && f.ValueKind == JsonValueKind.String
                    && DateOnly.TryParseExact(f.GetString(), "yyyy-MM-dd", CultureInfo.InvariantCulture, DateTimeStyles.None, out var fecha))
                {
                    fechas[numero] = fecha;
                }
            }

            return (fechas, null);
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException or JsonException or InvalidOperationException or ArgumentException or NotSupportedException)
        {
            logger.LogWarning(e, "Vidazmo: no se puede leer la lista de lo que se va");
            return ([], "El archivo no se puede leer o está mal escrito");
        }
    }
}
