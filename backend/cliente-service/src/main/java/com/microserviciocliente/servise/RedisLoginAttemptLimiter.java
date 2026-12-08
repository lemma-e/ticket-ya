package com.microserviciocliente.servise;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/** Shared admission budget for credential checks; no process-local fallback. */
@Component
public class RedisLoginAttemptLimiter {
    private static final DefaultRedisScript<Long> ADMIT = new DefaultRedisScript<>("""
            local function state(key)
                local raw = redis.call('GET', key)
                if not raw then return 0, 0 end
                local count = tonumber(raw)
                local ttl = redis.call('PTTL', key)
                if not count or count < 1 or count ~= math.floor(count) or ttl < 0 then
                    return -1, -1
                end
                return count, ttl
            end
            local function increment(key, count, window)
                if count == 0 then
                    redis.call('SET', key, '1', 'PX', window)
                else
                    redis.call('SET', key, tostring(count + 1), 'KEEPTTL')
                end
            end
            local global, globalTtl = state(KEYS[1])
            if global < 0 then return -1 end
            if global >= tonumber(ARGV[3]) then
                return math.max(1, math.ceil(globalTtl / 1000))
            end
            local account, accountTtl = state(KEYS[2])
            if account < 0 then return -1 end
            if account >= tonumber(ARGV[1]) then
                return math.max(1, math.ceil(accountTtl / 1000))
            end
            increment(KEYS[1], global, ARGV[4])
            increment(KEYS[2], account, ARGV[2])
            return 0
            """, Long.class);

    private final StringRedisTemplate redis;
    private final String prefix;
    private final String accountLimit;
    private final String accountWindowMillis;
    private final String globalLimit;
    private final String globalWindowMillis;

    public RedisLoginAttemptLimiter(
            StringRedisTemplate redis,
            @Value("${ticketya.auth.rate-limit.account-limit:5}") int accountLimit,
            @Value("${ticketya.auth.rate-limit.account-window-seconds:60}") int accountWindowSeconds,
            @Value("${ticketya.auth.rate-limit.global-limit:60}") int globalLimit,
            @Value("${ticketya.auth.rate-limit.global-window-seconds:10}") int globalWindowSeconds,
            @Value("${ticketya.auth.rate-limit.namespace:ticketya:login:v1:}") String prefix) {
        if (accountLimit < 1 || accountLimit > 1_000_000
                || globalLimit < 1 || globalLimit > 1_000_000
                || accountWindowSeconds < 1 || accountWindowSeconds > 3600
                || globalWindowSeconds < 1 || globalWindowSeconds > 3600
                || prefix == null || prefix.isBlank()) {
            throw new IllegalArgumentException("Configuracion de limite de login invalida");
        }
        this.redis = redis;
        this.prefix = prefix;
        this.accountLimit = Integer.toString(accountLimit);
        this.accountWindowMillis = Long.toString(accountWindowSeconds * 1000L);
        this.globalLimit = Integer.toString(globalLimit);
        this.globalWindowMillis = Long.toString(globalWindowSeconds * 1000L);
    }

    public void acquire(String id) {
        Long result;
        try {
            result = redis.execute(ADMIT, List.of(prefix + "global", prefix + "account:" + digest(id)),
                    accountLimit, accountWindowMillis, globalLimit, globalWindowMillis);
        } catch (DataAccessException ex) {
            // Do not expose Redis connection information or fall back to unlimited attempts.
            throw new LoginProtectionUnavailableException();
        }

        if (result == null || result < 0) throw new LoginProtectionUnavailableException();
        if (result > 0) throw new LoginRateLimitedException(result);
    }

    private static String digest(String id) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(id.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 no disponible", ex);
        }
    }
}
