import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class EventoOpenApiTest {

    @Test
    void documentaModificacionDeEventoPublicado() throws Exception {
        Map<?, ?> contrato;
        try (Reader reader = Files.newBufferedReader(contrato())) {
            contrato = new Yaml().load(reader);
        }

        Map<?, ?> paths = mapa(contrato.get("paths"));
        Map<?, ?> ruta = mapa(paths.get("/evento/{id}/modificar-publicado"));
        Map<?, ?> patch = mapa(ruta.get("patch"));

        List<?> parametros = (List<?>) patch.get("parameters");
        verificarParametro(parametros, "id", "path");
        verificarParametro(parametros, "idOrganizador", "query");

        assertTrue(((List<?>) patch.get("x-roles")).containsAll(
                List.of("ADMINISTRADOR", "ORGANIZADOR")));
        assertFalse(((List<?>) patch.get("security")).isEmpty());

        Map<?, ?> respuestas = mapa(patch.get("responses"));
        assertTrue(respuestas.keySet().containsAll(List.of("200", "400", "401", "403", "404", "409")));

        Map<?, ?> requestBody = mapa(patch.get("requestBody"));
        assertEquals(Boolean.TRUE, requestBody.get("required"));

        Map<?, ?> schema = mapa(mapa(mapa(requestBody.get("content"))
                .get("application/json")).get("schema"));
        assertEquals("#/components/schemas/ModificarEventoPublicadoRequest", schema.get("$ref"));

        Map<?, ?> schemas = mapa(mapa(contrato.get("components")).get("schemas"));
        Map<?, ?> request = mapa(schemas.get("ModificarEventoPublicadoRequest"));
        assertTrue(((List<?>) request.get("required")).containsAll(
                List.of("nombre", "descripcion", "fechaHora")));
    }

    @Test
    void documentaVisibilidadConJwtOpcionalYRecursosOcultos() throws Exception {
        Map<?, ?> contrato;
        try (Reader reader = Files.newBufferedReader(contrato())) {
            contrato = new Yaml().load(reader);
        }

        Map<?, ?> paths = mapa(contrato.get("paths"));
        for (String ruta : List.of("/evento/{id}", "/evento/{idEvento}/participantes")) {
            Map<?, ?> get = mapa(mapa(paths.get(ruta)).get("get"));
            assertEquals(List.of(Map.of(), Map.of("bearerAuth", List.of())), get.get("security"));
            assertTrue(mapa(get.get("responses")).keySet().containsAll(List.of("200", "401", "404")));
            String descripcion = (String) get.get("description");
            assertTrue(descripcion.contains("PUBLICADO") && descripcion.contains("AGOTADO"));
            assertTrue(descripcion.contains("ORGANIZADOR") && descripcion.contains("ADMINISTRADOR"));
        }
    }

    @Test
    void documentaRutaInternaConClaveYProyeccionLimitada() throws Exception {
        Map<?, ?> contrato;
        try (Reader reader = Files.newBufferedReader(contrato())) {
            contrato = new Yaml().load(reader);
        }

        Map<?, ?> get = mapa(mapa(mapa(contrato.get("paths"))
                .get("/evento/interno/eventos/{id}")).get("get"));
        assertEquals(Boolean.TRUE, get.get("x-internal"));
        assertEquals(List.of(Map.of("internalKey", List.of())), get.get("security"));
        assertTrue(mapa(get.get("responses")).keySet().containsAll(List.of("200", "401", "403", "404")));
        Map<?, ?> componentes = mapa(contrato.get("components"));
        Map<?, ?> clave = mapa(mapa(componentes.get("securitySchemes")).get("internalKey"));
        assertEquals("X-TicketYa-Internal", clave.get("name"));
        assertEquals("apiKey", clave.get("type"));
        Map<?, ?> schema = mapa(mapa(componentes.get("schemas")).get("EventoInterno"));
        assertEquals(java.util.Set.of("id", "nombre", "fechaHora", "estado", "demanda", "organizador"),
                mapa(schema.get("properties")).keySet());
    }

    private void verificarParametro(List<?> parametros, String nombre, String ubicacion) {
        assertTrue(parametros.stream().map(this::mapa).anyMatch(p ->
                nombre.equals(p.get("name")) && ubicacion.equals(p.get("in"))
                        && Boolean.TRUE.equals(p.get("required"))),
                "Falta parametro obligatorio " + nombre);
    }

    private Map<?, ?> mapa(Object valor) {
        assertInstanceOf(Map.class, valor, "Falta una seccion del contrato OpenAPI");
        return (Map<?, ?>) valor;
    }

    private Path contrato() {
        for (Path directorio = Path.of("").toAbsolutePath(); directorio != null;
             directorio = directorio.getParent()) {
            Path candidato = directorio.resolve("docs/openapi/evento-api.yaml");
            if (Files.isRegularFile(candidato)) return candidato;
        }
        throw new AssertionError("No se encontro docs/openapi/evento-api.yaml");
    }
}
