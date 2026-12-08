import com.microserviciocliente.servise.LoginProtectionUnavailableException;
import com.microserviciocliente.servise.LoginRateLimitedException;
import com.microserviciocliente.servise.RedisLoginAttemptLimiter;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RedisLoginAttemptLimiterTest {
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final RedisLoginAttemptLimiter limiter =
            new RedisLoginAttemptLimiter(redis, 5, 60, 60, 10, "synthetic:");

    @Test
    void errorDeRedisNoPermiteContinuar() {
        when(redis.execute(org.mockito.ArgumentMatchers.<RedisScript<Long>>any(), anyList(),
                eq("5"), eq("60000"), eq("60"), eq("10000")))
                .thenThrow(new DataAccessResourceFailureException("synthetic failure"));
        assertThrows(LoginProtectionUnavailableException.class, () -> limiter.acquire("cuenta"));
    }

    @Test
    void resultadoAusenteNoPermiteContinuar() {
        when(redis.execute(org.mockito.ArgumentMatchers.<RedisScript<Long>>any(), anyList(),
                eq("5"), eq("60000"), eq("60"), eq("10000"))).thenReturn(null);
        assertThrows(LoginProtectionUnavailableException.class, () -> limiter.acquire("cuenta"));
    }

    @Test
    void traduceTiempoRestanteDelLimitador() {
        when(redis.execute(org.mockito.ArgumentMatchers.<RedisScript<Long>>any(), anyList(),
                eq("5"), eq("60000"), eq("60"), eq("10000"))).thenReturn(7L);
        var ex = assertThrows(LoginRateLimitedException.class, () -> limiter.acquire("cuenta"));
        assertEquals(7L, ex.retryAfterSeconds());
    }

    @Test
    void parametrosInvalidosImpidenArranque() {
        assertThrows(IllegalArgumentException.class,
                () -> new RedisLoginAttemptLimiter(redis, 0, 60, 60, 10, "synthetic:"));
        assertThrows(IllegalArgumentException.class,
                () -> new RedisLoginAttemptLimiter(redis, 5, 0, 60, 10, "synthetic:"));
        assertThrows(IllegalArgumentException.class,
                () -> new RedisLoginAttemptLimiter(redis, 5, 60, 0, 10, "synthetic:"));
        assertThrows(IllegalArgumentException.class,
                () -> new RedisLoginAttemptLimiter(redis, 5, 60, 60, 0, "synthetic:"));
    }
}
