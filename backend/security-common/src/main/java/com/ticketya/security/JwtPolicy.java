package com.ticketya.security;

import org.springframework.core.convert.converter.Converter;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.MappedJwtClaimSetConverter;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;

import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Single token profile used by both servlet and reactive resource servers. */
public final class JwtPolicy {
    public static final String ISSUER = "ticketya";
    public static final String AUDIENCE = "ticketya-api";
    public static final Duration LIFETIME = Duration.ofHours(1);
    public static final Duration CLOCK_SKEW = Duration.ofSeconds(60);
    private static final Set<String> ROLES =
            Set.of("CLIENTE", "ORGANIZADOR", "ADMINISTRADOR", "PERSONAL_ACCESO");

    private JwtPolicy() {}

    public static boolean validRole(Object role) {
        return role instanceof String value && ROLES.contains(value);
    }

    public static boolean validSubject(Object subject) {
        return subject instanceof String value && !value.isBlank();
    }

    public static JwtDecoder servletDecoder(RSAPublicKey key) {
        var decoder = NimbusJwtDecoder.withPublicKey(key)
                .signatureAlgorithm(SignatureAlgorithm.RS256).build();
        decoder.setClaimSetConverter(requiredClaims());
        decoder.setJwtValidator(validator(key));
        return decoder;
    }

    public static ReactiveJwtDecoder reactiveDecoder(RSAPublicKey key) {
        var decoder = NimbusReactiveJwtDecoder.withPublicKey(key)
                .signatureAlgorithm(SignatureAlgorithm.RS256).build();
        decoder.setClaimSetConverter(requiredClaims());
        decoder.setJwtValidator(validator(key));
        return decoder;
    }

    // Check mandatory claims before Spring's mapping can synthesize timestamps
    // or coerce a malformed claim into a String.
    private static Converter<Map<String, Object>, Map<String, Object>> requiredClaims() {
        var mapper = MappedJwtClaimSetConverter.withDefaults(Map.of());
        return claims -> {
            if (claims.get("iat") == null || claims.get("exp") == null
                    || claims.get("iss") == null || claims.get("aud") == null
                    || !validSubject(claims.get("sub")) || !validRole(claims.get("roles"))) {
                throw new BadJwtException("JWT claims missing or invalid");
            }
            return mapper.convert(claims);
        };
    }

    private static OAuth2TokenValidator<Jwt> validator(RSAPublicKey key) {
        String expectedKid = JwtPublicKey.keyId(key);
        return new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(ISSUER),
                jwt -> validateProfile(jwt, expectedKid));
    }

    private static OAuth2TokenValidatorResult validateProfile(Jwt jwt, String expectedKid) {
        Instant now = Instant.now();
        Instant issued = jwt.getIssuedAt();
        Instant expires = jwt.getExpiresAt();
        Instant notBefore = jwt.getNotBefore();
        if (!"JWT".equals(jwt.getHeaders().get("typ"))
                || !expectedKid.equals(jwt.getHeaders().get("kid"))
                || !List.of(AUDIENCE).equals(jwt.getAudience())
                || !validSubject(jwt.getClaims().get("sub"))
                || !validRole(jwt.getClaims().get("roles"))
                || issued == null || expires == null
                || issued.isAfter(now.plus(CLOCK_SKEW))
                || !expires.isAfter(issued)
                || Duration.between(issued, expires).compareTo(LIFETIME) > 0
                || expires.isBefore(now.minus(CLOCK_SKEW))
                || (notBefore != null && (notBefore.isAfter(now.plus(CLOCK_SKEW))
                    || !notBefore.isBefore(expires)))) {
            return OAuth2TokenValidatorResult.failure(
                    new OAuth2Error("invalid_token", "JWT does not match Ticket-Ya token profile", null));
        }
        return OAuth2TokenValidatorResult.success();
    }
}
