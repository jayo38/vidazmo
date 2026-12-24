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

    [HttpPost("Restaurar")]
    public Task<IActionResult> Devolver([FromBody] Restaurar pedido, CancellationToken cancelar)
        => pedido.Ids is not { Count: > 0 and <= MaximoIds }
            ? Task.FromResult(Error(StatusCodes.Status400BadRequest, "No has elegido nada para restaurar"))
            // Aunque se cierre la pantalla, lo empezado se termina
            : Pedir(HttpMethod.Post, "papelera/restaurar", Json(pedido.Ids), CancellationToken.None);

    private async Task<IActionResult> Pedir(HttpMethod metodo, string ruta, HttpContent? cuerpo, CancellationToken cancelar)
    {
        // Las claves de API no llevan usuario: se quedan fuera
        var usuario = Guid.TryParse(User.FindFirst("Jellyfin-UserId")?.Value, out var id) && id != Guid.Empty
            ? usuarios.GetUserById(id)
            : null;
        if (usuario is null || !usuario.HasPermission(PermissionKind.EnableContentDeletion))
        {
            return Error(StatusCodes.Status403Forbidden, "Tu cuenta no puede usar la papelera");
        }

        var cabecera = Request.Headers.Authorization.ToString();
        if (cabecera.Length == 0)
        {
            return Error(StatusCodes.Status401Unauthorized, "Vuelve a iniciar sesión");
        }

        if (!Uri.TryCreate(Complemento.Instancia?.Configuration.PapeleraUrl, UriKind.Absolute, out var servicio))
        {
            return Error(StatusCodes.Status503ServiceUnavailable, "Este servidor no tiene papelera");
        }

        try
        {
            using var pedido = new HttpRequestMessage(metodo, new Uri(servicio, "/" + ruta)) { Content = cuerpo };
            pedido.Headers.TryAddWithoutValidation("Authorization", cabecera);
            pedido.Headers.Accept.Add(new MediaTypeWithQualityHeaderValue("application/json"));
            using var respuesta = await Cliente.SendAsync(pedido, cancelar).ConfigureAwait(false);
            var texto = await respuesta.Content.ReadAsStringAsync(cancelar).ConfigureAwait(false);
            using (JsonDocument.Parse(texto))
            {
                // Solo se deja pasar JSON válido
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
        catch (Exception e) when (e is HttpRequestException or JsonException or TaskCanceledException && !cancelar.IsCancellationRequested)
        {
            logger.LogWarning(e, "Vidazmo: la papelera no responde");
            return Error(StatusCodes.Status503ServiceUnavailable, "La papelera no responde. Prueba en un rato");
        }
    }

    // Con el tamaño puesto: los servidores sencillos no admiten envíos por trozos
    private static StringContent Json(IReadOnlyList<string> ids)
        => new(JsonSerializer.Serialize(new { ids }), Encoding.UTF8, "application/json");

    private static IActionResult Error(int codigo, string texto)
        => new ObjectResult(new Dictionary<string, string> { ["error"] = texto }) { StatusCode = codigo };
}
