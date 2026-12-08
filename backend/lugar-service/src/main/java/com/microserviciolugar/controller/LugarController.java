package com.microserviciolugar.controller;


import com.microserviciolugar.entity.AsientoEntity;
import com.microserviciolugar.entity.LugarEntity;
import com.microserviciolugar.entity.SectorEntity;
import com.microserviciolugar.service.LugarService;
import com.microserviciolugar.dto.ReservaAsientoRequest;
import com.microserviciolugar.dto.CrearLugarRequest;
import com.microserviciolugar.dto.CrearSectorRequest;
import com.microserviciolugar.exception.ReservaAsientoException;
import com.microserviciolugar.exception.ReservaCuotaNoDisponibleException;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.access.prepost.PreAuthorize;

import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/lugares")
public class LugarController {

    @Autowired
    private LugarService lugarService;

    // --- GESTIÓN DE RECINTOS (LUGAR) ---
    @PostMapping
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    public ResponseEntity<?> crearLugar(@RequestBody CrearLugarRequest solicitud) {
        try {
            LugarEntity nuevoLugar = lugarService.guardarLugar(solicitud);
            return ResponseEntity.status(HttpStatus.CREATED).body(nuevoLugar);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    /**
     * Obtener todos los lugares registrados
     * @return lista de lugares
     */
    @GetMapping
    public ResponseEntity<List<LugarEntity>> listarLugares() {
        // Obtener todos los lugares desde el servicio
        return ResponseEntity.ok(lugarService.listarTodosLosLugares());
    }


    /** Los lugares antiguos pueden actualizar su ciudad sin perder los sectores. */
    @PatchMapping("/{idLugar}/ciudad")
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    public ResponseEntity<?> actualizarCiudad(@PathVariable Long idLugar, @RequestParam String ciudad) {
        try {
            return ResponseEntity.ok(lugarService.actualizarCiudad(idLugar, ciudad));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    @GetMapping("/buscarPorCiudad")
    public ResponseEntity<?> buscarPorCiudad(@RequestParam String ciudad) {
        try {
            return ResponseEntity.ok(lugarService.buscarIdsPorCiudad(ciudad));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    /** Precio mas bajo por evento para ordenar resultados de busqueda. */
    @PostMapping("/interno/eventos/precios-minimos")
    public ResponseEntity<Map<String, BigDecimal>> preciosMinimosPorEvento(@RequestBody List<String> idsEventos) {
        return ResponseEntity.ok(lugarService.preciosMinimosPorEvento(idsEventos));
    }

    // --- GESTIÓN DE SECTORES ---

    @PostMapping("/sectores")
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    public ResponseEntity<?> crearSector(@RequestBody CrearSectorRequest solicitud) {
        try {
            SectorEntity nuevoSector = lugarService.guardarSector(solicitud);
            return ResponseEntity.status(HttpStatus.CREATED).body(nuevoSector);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    /**
     * Devolver el precio oficial del sector para una compra
     */
    @GetMapping("/interno/sectores/{idSector}/precio")
    public ResponseEntity<?> obtenerPrecioSector(
            @PathVariable Long idSector, @RequestParam String idEvento) {
        try {
            BigDecimal precio = lugarService.obtenerPrecioSector(idSector, idEvento);
            return ResponseEntity.ok(Map.of(
                    "idSector", idSector,
                    "idEvento", idEvento,
                    "precio", precio));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(e.getMessage());
        }
    }

    // --- EL CORAZÓN DEL SISTEMA: RESERVAS Y ASIENTOS ---

    /**
     * Endpoint para reservar un asiento temporalmente.
     * Body esperado: {"idAsiento": 1, "idCliente": "ID_DE_MONGO"}
     */
    @PostMapping("/reservar")
    @PreAuthorize("hasRole('ADMINISTRADOR') or (hasRole('CLIENTE') and #request.idCliente == authentication.name)")
    public ResponseEntity<?> reservarAsiento(
            @Valid @RequestBody ReservaAsientoRequest request) {

        try {
            AsientoEntity asientoReservado = lugarService.reservarAsiento(
                    request.getIdAsiento(),
                    request.getIdCliente());

            return ResponseEntity.ok(asientoReservado);

        } catch (ReservaCuotaNoDisponibleException e) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(e.getMessage());
        } catch (ReservaAsientoException e) {

            HttpStatus estado = switch (e.getMotivo()) {
                case SOLICITUD_INVALIDA -> HttpStatus.BAD_REQUEST;
                case NO_ENCONTRADO -> HttpStatus.NOT_FOUND;
                case CONFLICTO -> HttpStatus.CONFLICT;
            };

            return ResponseEntity.status(estado).body(e.getMessage());

        } catch (RuntimeException e) {

            log.error("Error reservando asiento {}", request.getIdAsiento(), e);

            return ResponseEntity.internalServerError()
                    .body("No se pudo reservar el asiento");
        }
    }

    /**
     * Confirmar la venta de un asiento
     * Asociar el ticket a la venta
     *
     * @param request datos de la venta
     * @return resultado de la confirmacion
     */
    @PostMapping("/asiento/confirmar")
    public ResponseEntity<?> confirmarVenta(@RequestBody Map<String, Object> request) {
        // 1) Verificar los datos recibidos
        if (request.get("idAsiento") == null || request.get("idCliente") == null || request.get("idTicket") == null) {
            return ResponseEntity.badRequest().body("Faltan datos de la venta");
        }
        try {
            // 2) Obtener los datos
            Long idAsiento = Long.valueOf(request.get("idAsiento").toString());
            String idCliente = request.get("idCliente").toString();
            Long idTicket = Long.valueOf(request.get("idTicket").toString());
            // 3) Confirmar la venta
            lugarService.confirmarVenta(idAsiento, idCliente, idTicket);
            return ResponseEntity.ok("Venta confirmada correctamente");
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    /**
     * Cancelar una reserva realizada por un cliente
     *
     * @param idAsiento ID del asiento
     * @param idCliente ID del cliente
     * @return resultado de la cancelacion
     */
    @DeleteMapping("/reservas/{idAsiento}")
    @PreAuthorize("hasRole('ADMINISTRADOR') or (hasRole('CLIENTE') and #idCliente == authentication.name) or @internoAuth.esInterna()")
    public ResponseEntity<?> cancelarReserva(@PathVariable Long idAsiento, @RequestParam String idCliente) {
        try {
            // 1) Cancelar la reserva del cliente
            lugarService.cancelarReserva(idAsiento, idCliente);
            return ResponseEntity.ok("Reserva cancelada correctamente");
        } catch (RuntimeException e) {
            // 2) Informar si no se pudo cancelar
            return ResponseEntity.status(HttpStatus.CONFLICT).body(e.getMessage());
        }
    }

    /**
     * Liberar un asiento despues de una devolucion
     * Verificar el ticket asociado a la venta
     *
     * @param idAsiento ID del asiento
     * @param idTicket ID del ticket devuelto
     * @return resultado de la liberacion
     */
    @PostMapping("/interno/asientos/{idAsiento}/liberar-venta")
    public ResponseEntity<?> liberarAsientoVendido(@PathVariable Long idAsiento, @RequestParam Long idTicket) {
        try {
            // 1) Liberar el asiento vendido
            lugarService.liberarAsientoVendido(idAsiento, idTicket);
            // 2) Confirmar la liberacion
            return ResponseEntity.ok("Asiento liberado correctamente");
        } catch (RuntimeException e) {
            // 3) Informar si no se pudo liberar
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(e.getMessage());
        }
    }

    @GetMapping("/buscarPorUbicacion")
    public ResponseEntity<List<Long>> buscarPorUbicacion(
            @RequestParam Double lat,
            @RequestParam Double lon) {

        List<Long> ids = lugarService.buscarIdsPorUbicacionExacta(lat, lon);
        return ResponseEntity.ok(ids);
    }


    @GetMapping("/sectores/{idSector}/asientos")
    public ResponseEntity<?> listarAsientosPublicos(@PathVariable Long idSector) {
        try {
            return ResponseEntity.ok(lugarService.listarAsientosPublicos(idSector));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(e.getMessage());
        }
    }

    /**
     * Crear un asiento dentro de un sector
     *
     * @param request datos del asiento
     * @return asiento creado
     */
    @PostMapping("/asientos")
    @PreAuthorize("hasRole('ADMINISTRADOR')")
    public ResponseEntity<?> crearAsiento(@RequestBody Map<String, Object> request) {
        // 1) Verificar los datos
        if (request.get("idSector") == null || request.get("fila") == null || request.get("columna") == null) {
            return ResponseEntity.badRequest().body("Faltan datos del asiento");
        }
        try {
            // 2) Obtener los datos
            Long idSector = Long.valueOf(request.get("idSector").toString());
            String fila = request.get("fila").toString();
            Integer columna = Integer.valueOf(request.get("columna").toString());
            // 3) Crear el asiento
            AsientoEntity asiento = lugarService.crearAsiento(idSector, fila, columna);
            // 4) Devolver el asiento creado
            return ResponseEntity.status(HttpStatus.CREATED).body(asiento);
        } catch (NumberFormatException e) {
            return ResponseEntity.badRequest().body("ID o columna no validos");
        } catch (org.springframework.dao.DataIntegrityViolationException | IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body("El asiento ya existe o esta duplicado");
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }

    /**
     * Validar una reserva para la emision de tickets
     */
    @PostMapping("/interno/reservas/validar")
    public ResponseEntity<?> validarReserva(@RequestBody Map<String, Object> request) {
        try {
            // 1) Obtener los datos
            Long idAsiento = Long.valueOf(request.get("idAsiento").toString());
            String idCliente = request.get("idCliente").toString();
            Long idSector = Long.valueOf(request.get("idSector").toString());
            String idEvento = request.get("idEvento").toString();
            // 2) Validar la reserva
            lugarService.validarReserva(idAsiento, idCliente, idSector, idEvento);
            // 3) Confirmar que es valida
            return ResponseEntity.ok("Reserva valida");
        } catch (RuntimeException e) {
            // 4) Informar el error
            return ResponseEntity.status(HttpStatus.CONFLICT).body(e.getMessage());
        }
    }

    /**
     * Consultar si un evento tiene lugar, sectores y precios configurados
     * Lo utiliza el MicroservicioEvento antes de publicar
     */
    @GetMapping("/interno/eventos/{idEvento}/configuracion")
    public ResponseEntity<?> verificarConfiguracionEvento(@PathVariable String idEvento,
            @RequestParam Long idLugar) {
        try {
            return ResponseEntity.ok(lugarService.verificarConfiguracionEvento(idEvento, idLugar));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        }
    }
}
