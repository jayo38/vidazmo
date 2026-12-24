using System.Net;
using System.Net.Http.Headers;
using System.Text;
using System.Text.Json;
using Jellyfin.Data;
using Jellyfin.Database.Implementations.Enums;
using MediaBrowser.Controller.Library;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Http;
using Microsoft.AspNetCore.Mvc;
using Microsoft.Extensions.Logging;

namespace Vidazmo.Web;

public record Restaurar(IReadOnlyList<string>? Ids);

/// <summary>
/// Puente con el servicio de la papelera del servidor, que no es accesible desde fuera.
/// Solo para usuarios que pueden borrar; el servicio lo vuelve a comprobar con la cabecera del usuario.
/// </summary>
[ApiController]
[Authorize]
[Route("Vidazmo/Papelera")]
public class PapeleraController(IUserManager usuarios, ILogger<PapeleraController> logger) : ControllerBase
{
    private const int MaximoBytes = 10_000_000;
    private const int MaximoIds = 5000;

    // Restaurar puede tardar si hay que mover vídeos
    private static readonly HttpClient Cliente = new(new SocketsHttpHandler
    {
        AllowAutoRedirect = false,
        UseProxy = false,
        ConnectTimeout = TimeSpan.FromSeconds(5)
    })
    {
        Timeout = TimeSpan.FromMinutes(3),
        MaxResponseContentBufferSize = MaximoBytes
    };

    private static readonly int[] Codigos = [200, 400, 401, 403, 404, 500, 503];

    [HttpGet]
    public Task<IActionResult> Lista(CancellationToken cancelar) => Pedir(HttpMethod.Get, "papelera", null, cancelar);

    [HttpGet("Portada/{id}")]
    public async Task<IActionResult> Portada(string id, CancellationToken cancelar)
    {
        if (id.Length > 300 || id is "." or "..")
        {
            return Error(StatusCodes.Status400BadRequest, "Portada no válida");
        }

        var (respuesta, error) = await Enviar(HttpMethod.Get, "papelera/portada/" + Uri.EscapeDataString(id), null, cancelar).ConfigureAwait(false);
        using (respuesta)
        {
            var tipo = respuesta?.Content.Headers.ContentType?.MediaType;
            if (error is not null)
            {
                return error;
            }

            if (respuesta!.StatusCode != HttpStatusCode.OK || tipo is not ("image/jpeg" or "image/png" or "image/webp"))
            {
                return NotFound();
            }

            Response.Headers.CacheControl = "private, max-age=3600";
            Response.Headers.XContentTypeOptions = "nosniff";
            // Ya está entera en memoria
            return File(await respuesta.Content.ReadAsByteArrayAsync(cancelar).ConfigureAwait(false), tipo);
        }
    }

    [HttpPost("Restaurar")]
    public Task<IActionResult> Devolver([FromBody] Restaurar pedido, CancellationToken cancelar)
        => pedido.Ids is not { Count: > 0 and <= MaximoIds }
            ? Task.FromResult(Error(StatusCodes.Status400BadRequest, "No has elegido nada para restaurar"))
            // Aunque se cierre la pantalla, lo empezado se termina
            : Pedir(HttpMethod.Post, "papelera/restaurar", Json(pedido.Ids), CancellationToken.None);

    private async Task<IActionResult> Pedir(HttpMethod metodo, string ruta, HttpContent? cuerpo, CancellationToken cancelar)
    {
        var (respuesta, error) = await Enviar(metodo, ruta, cuerpo, cancelar).ConfigureAwait(false);
        using (respuesta)
        {
            if (error is not null)
            {
                return error;
            }

            var texto = await respuesta!.Content.ReadAsStringAsync(cancelar).ConfigureAwait(false);
            try
            {
                // Solo se deja pasar JSON válido
                using var json = JsonDocument.Parse(texto);
            }
            catch (JsonException e)
            {
                logger.LogWarning(e, "Vidazmo: respuesta rara de la papelera");
                return Error(StatusCodes.Status503ServiceUnavailable, "La papelera no responde. Prueba en un rato");
            }

            Response.Headers.CacheControl = "no-store";
            var codigo = (int)respuesta.StatusCode;
            return new ContentResult
            {
                Content = texto,
                ContentType = "application/json; charset=utf-8",
                StatusCode = Array.IndexOf(Codigos, codigo) >= 0 ? codigo : StatusCodes.Status500InternalServerError
            };
        }
    }

    private async Task<(HttpResponseMessage? Respuesta, IActionResult? Error)> Enviar(HttpMethod metodo, string ruta, HttpContent? cuerpo, CancellationToken cancelar)
    {
        // Las claves de API no llevan usuario: se quedan fuera
        var usuario = Guid.TryParse(User.FindFirst("Jellyfin-UserId")?.Value, out var id) && id != Guid.Empty
            ? usuarios.GetUserById(id)
            : null;
        if (usuario is null || !usuario.HasPermission(PermissionKind.EnableContentDeletion))
        {
            return (null, Error(StatusCodes.Status403Forbidden, "Tu cuenta no puede usar la papelera"));
        }

        var cabecera = Request.Headers.Authorization.ToString();
        if (cabecera.Length == 0)
        {
            return (null, Error(StatusCodes.Status401Unauthorized, "Vuelve a iniciar sesión"));
        }

        if (!Uri.TryCreate(Complemento.Instancia?.Configuration.PapeleraUrl, UriKind.Absolute, out var servicio))
        {
            return (null, Error(StatusCodes.Status503ServiceUnavailable, "Este servidor no tiene papelera"));
        }

        try
        {
            using var pedido = new HttpRequestMessage(metodo, new Uri(servicio, "/" + ruta)) { Content = cuerpo };
            pedido.Headers.TryAddWithoutValidation("Authorization", cabecera);
            pedido.Headers.Accept.Add(new MediaTypeWithQualityHeaderValue("*/*"));
            return (await Cliente.SendAsync(pedido, cancelar).ConfigureAwait(false), null);
        }
        catch (Exception e) when (e is HttpRequestException || (e is TaskCanceledException && !cancelar.IsCancellationRequested))
        {
            logger.LogWarning(e, "Vidazmo: la papelera no responde");
            return (null, Error(StatusCodes.Status503ServiceUnavailable, "La papelera no responde. Prueba en un rato"));
        }
    }

    // Con el tamaño puesto: los servidores sencillos no admiten envíos por trozos
    private static StringContent Json(IReadOnlyList<string> ids)
        => new(JsonSerializer.Serialize(new { ids }), Encoding.UTF8, "application/json");

    private static IActionResult Error(int codigo, string texto)
        => new ObjectResult(new Dictionary<string, string> { ["error"] = texto }) { StatusCode = codigo };
}
