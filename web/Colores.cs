using System.Globalization;
using MediaBrowser.Controller.Library;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Mvc;

namespace Vidazmo.Web;

/// <summary>
/// El color de cada usuario sin foto. Se reparte aquí, y no en la web, para que no salgan dos iguales y sea el mismo en todos los aparatos.
/// Sin sesión, porque hace falta al elegir usuario: solo contesta a quien ya tiene el código del usuario, y no dice nombres ni cuántos hay.
/// </summary>
[ApiController]
[AllowAnonymous]
[Route("Vidazmo/Colores")]
public class ColoresController(IUserManager usuarios) : ControllerBase
{
    // Los mismos que hay en usuarios.js. Con más usuarios que colores se repite el menos usado
    private const int Cuantos = 12;

    private static readonly Lock Turno = new();

    [HttpGet]
    public IActionResult Mirar([FromQuery] string ids)
    {
        var pedidos = (ids ?? string.Empty).Split(',').Take(200)
            .Select(i => Guid.TryParse(i, out var id) ? id : Guid.Empty)
            .Where(i => i != Guid.Empty)
            .ToHashSet();
        return Ok(Repartir().Where(c => pedidos.Contains(c.Key)).ToDictionary(c => c.Key.ToString("N"), c => c.Value));
    }

    private Dictionary<Guid, int> Repartir()
    {
        lock (Turno)
        {
            var complemento = Complemento.Instancia!;
            var todos = usuarios.GetUsers().Select(u => u.Id).ToList();
            var puestos = new Dictionary<Guid, int>();
            foreach (var linea in complemento.Configuration.Colores)
            {
                var partes = linea.Split(':');
                if (partes.Length == 2 && Guid.TryParse(partes[0], out var id) && todos.Contains(id)
                    && int.TryParse(partes[1], CultureInfo.InvariantCulture, out var n) && n is >= 0 and < Cuantos)
                {
                    puestos[id] = n;
                }
            }

            var nuevos = todos.Where(id => !puestos.ContainsKey(id)).ToList();
            foreach (var id in nuevos)
            {
                puestos[id] = Enumerable.Range(0, Cuantos).MinBy(n => puestos.Values.Count(v => v == n));
            }

            if (nuevos.Count > 0)
            {
                complemento.Configuration.Colores = [.. puestos.Select(c => string.Create(CultureInfo.InvariantCulture, $"{c.Key:N}:{c.Value}"))];
                complemento.SaveConfiguration();
            }

            return puestos;
        }
    }
}
