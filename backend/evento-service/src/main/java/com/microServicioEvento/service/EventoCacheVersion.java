package com.microServicioEvento.service;

import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.stereotype.Component;

import java.util.Objects;
import java.util.UUID;

/**
 * Version compartida entre todas las instancias de Evento.
 * Las lecturas iniciadas antes de una cancelacion escriben con la version anterior.
 * Las entradas anteriores dejan de ser consultadas y expiran por el TTL de Redis.
 */
@Component
public class EventoCacheVersion {
    private static final String CACHE = "version-eventos";
    private static final String CLAVE = "version";

    private final CacheManager cacheManager;

    public EventoCacheVersion(CacheManager cacheManager) {
        this.cacheManager = cacheManager;
    }

    public String actual() {
        Cache cache = cache();
        String version = cache.get(CLAVE, String.class);
        if (version != null) {
            return version;
        }

        // Un UUID nuevo evita reutilizar claves si Redis expira o elimina la version.
        String nueva = UUID.randomUUID().toString();
        Cache.ValueWrapper existente = cache.putIfAbsent(CLAVE, nueva);
        return existente == null ? nueva : (String) existente.get();
    }

    public void avanzar() {
        cache().put(CLAVE, UUID.randomUUID().toString());
    }

    private Cache cache() {
        return Objects.requireNonNull(cacheManager.getCache(CACHE),
                "No se encontro la cache de version de eventos");
    }
}
