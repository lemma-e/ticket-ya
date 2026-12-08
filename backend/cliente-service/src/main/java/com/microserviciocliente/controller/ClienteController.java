package com.microserviciocliente.controller;


import com.microserviciocliente.entity.ClienteEntity;
import com.ticketya.http.Paginacion;
import com.microserviciocliente.entity.PreferenciasEntity;
import com.microserviciocliente.dto.NotificacionCancelacionRequest;
import com.microserviciocliente.dto.EventoEntityDTO;
import com.microserviciocliente.dto.NotificacionRequest;
import com.microserviciocliente.dto.NotificacionPublicacionRequest;
import com.microserviciocliente.servise.NotificacionService;
import com.microserviciocliente.dto.ClienteRegistroRequest;
import com.microserviciocliente.dto.ClienteResponse;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpHeaders;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.access.prepost.PreAuthorize;
import com.microserviciocliente.dto.LoginRequest;
import com.microserviciocliente.servise.LoginService;
import com.microserviciocliente.servise.LoginRateLimitedException;
import com.microserviciocliente.servise.LoginProtectionUnavailableException;
import com.microserviciocliente.servise.ClienteService;
import com.microserviciocliente.servise.PreferenciasService;
import com.microserviciocliente.servise.RecomendacionService;
import org.springframework.web.client.RestClientException;
import java.util.NoSuchElementException;


@RestController
@RequestMapping("/clientes")
public class ClienteController {

    @Autowired
    private ClienteService clienteService;

    @Autowired
    private PreferenciasService preferenciasService;

    @Autowired
    private NotificacionService notificacionService;

    @Autowired
    private RecomendacionService recomendacionService;
    @Autowired
    private LoginService loginService;

    @PostMapping
    public ResponseEntity<ClienteResponse> crearCliente(
            @RequestBody ClienteRegistroRequest solicitud) {

        if (solicitud == null ||
                (solicitud.id() != null && !solicitud.id().isBlank())) {
            return ResponseEntity.badRequest().build();
        }

        ClienteEntity cliente = new ClienteEntity();
        cliente.setId(solicitud.id());
        cliente.setNombre(solicitud.nombre());
        cliente.setEmail(solicitud.email());
        cliente.setPassword(solicitud.password());

        try {
            ClienteEntity nuevoCliente = clienteService.save(cliente);

            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(ClienteResponse.desde(nuevoCliente));

        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().build();
        }
    }

    // ENDPOINT: Guardar preferencias de un cliente
    // POST http://localhost:8081/clientes/preferencias
    @PostMapping("/preferencias")
    @PreAuthorize("hasRole('ADMINISTRADOR') or (hasRole('CLIENTE') and #preferencias.idCliente == authentication.name)")
    public ResponseEntity<PreferenciasEntity> guardarPreferencias(@RequestBody PreferenciasEntity preferencias) {
        PreferenciasEntity prefGuardada = preferenciasService.savePreferencia(preferencias);
        return new ResponseEntity<>(prefGuardada, HttpStatus.CREATED);
    }

    // Punto 10: recomendaciones personales y por clientes con gustos similares
    // GET http://localhost:8081/clientes/{id}/recomendaciones
    @GetMapping("/{id}/recomendaciones")
    @PreAuthorize("hasRole('ADMINISTRADOR') or (hasRole('CLIENTE') and #id == authentication.name)")
    public ResponseEntity<?> obtenerRecomendaciones(@PathVariable String id) {
        try {
            List<EventoEntityDTO> recomendaciones = recomendacionService.obtenerRecomendaciones(id);
            return ResponseEntity.ok(recomendaciones);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        } catch (NoSuchElementException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(e.getMessage());
        } catch (RestClientException e) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body("No se pudieron consultar los eventos o lugares");
        }
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasRole('ADMINISTRADOR') or (hasRole('CLIENTE') and #id == authentication.name)")
    public ResponseEntity<ClienteResponse> obtenerCliente(
            @PathVariable String id) {

        ClienteEntity cliente = clienteService.findById(id);

        return cliente != null
                ? ResponseEntity.ok(ClienteResponse.desde(cliente))
                : ResponseEntity.notFound().build();
    }

    @PatchMapping("/{id}/email")
    @PreAuthorize("hasRole('ADMINISTRADOR') or (hasRole('CLIENTE') and #id == authentication.name)")
    public ResponseEntity<?> actualizarEmail(
            @PathVariable String id,
            @RequestBody java.util.Map<String, String> datos) {

        try {
            return ResponseEntity.ok(ClienteResponse.desde(
                    clienteService.actualizarEmail(id, datos.get("email"))));

        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    // Avisos internos que llegan desde Ticket
    @PostMapping("/interno/notificaciones/compra")
    public ResponseEntity<?> recibirCompra(@RequestBody NotificacionRequest datos) {
        try {
            return ResponseEntity.ok(notificacionService.recibirCompra(datos));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    @PostMapping("/interno/notificaciones/cambio")
    public ResponseEntity<?> recibirCambio(@RequestBody NotificacionRequest datos) {
        try {
            return ResponseEntity.ok(notificacionService.recibirCambio(datos));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    // Evento informa cuando se publica un artista favorito
    @PostMapping("/interno/notificaciones/publicacion")
    public ResponseEntity<?> recibirPublicacion(@RequestBody NotificacionPublicacionRequest datos) {
        try {
            return ResponseEntity.ok(java.util.Map.of("notificados", notificacionService.recibirPublicacion(datos)));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    // Ticket envia este aviso cuando cancela un evento
    // El correo se procesa despues, sin bloquear la cancelacion
    @PostMapping("/interno/notificaciones/cancelacion")
    public ResponseEntity<?> recibirCancelacion(@RequestBody NotificacionCancelacionRequest datos) {
        try {
            return ResponseEntity.ok(notificacionService.recibirCancelacion(datos));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    // Bandeja de notificaciones que consulta el comprador desde el Gateway
    @GetMapping("/{id}/notificaciones")
    @PreAuthorize("hasRole('ADMINISTRADOR') or (hasRole('CLIENTE') and #id == authentication.name)")
    public ResponseEntity<?> consultarNotificaciones(@PathVariable String id,
            @RequestParam(required = false) Integer pagina,
            @RequestParam(required = false) Integer tamano) {
        try {
            Paginacion paginacion = Paginacion.opcional(pagina, tamano);
            return ResponseEntity.ok(paginacion == null
                    ? notificacionService.listarPorCliente(id)
                    : notificacionService.listarPorCliente(id, paginacion));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    // Un unico login para cliente, organizador, administrador y personal de acceso
    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody LoginRequest datos) {
        try {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                    .body(loginService.ingresar(datos.idUsuario(), datos.password()));
        } catch (LoginRateLimitedException e) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header(HttpHeaders.RETRY_AFTER, Long.toString(e.retryAfterSeconds()))
                    .cacheControl(CacheControl.noStore()).body("Demasiados intentos. Intenta mas tarde");
        } catch (LoginProtectionUnavailableException e) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .cacheControl(CacheControl.noStore()).body("Inicio de sesion temporalmente no disponible");
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .cacheControl(CacheControl.noStore()).body("Usuario o contraseña incorrectos");
        }
    }
}
