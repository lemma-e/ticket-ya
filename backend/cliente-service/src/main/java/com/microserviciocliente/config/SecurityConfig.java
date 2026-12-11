package com.microserviciocliente.config;

import com.ticketya.security.JwtPolicy;
import com.ticketya.security.InternalLink;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Collections;
import com.ticketya.security.JwtPublicKey;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.authorization.AuthorizationDecision;


@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {
    @Value("${ticketya.internal.evento-cliente.key:}") private String keyEventoCliente;
    @Value("${ticketya.internal.ticket-cliente.key:}") private String keyTicketCliente;

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public JwtDecoder jwtDecoder(@Value("${ticketya.jwt.public-key-file}") String file) {
        return JwtPolicy.servletDecoder(JwtPublicKey.load(file));
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        InternalLink.requireDistinct(keyEventoCliente, keyTicketCliente);
        var authorities = new JwtGrantedAuthoritiesConverter();
        authorities.setAuthoritiesClaimName("roles");
        authorities.setAuthorityPrefix("ROLE_");
        var converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(authorities);
        return http.csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        // Solo las operaciones internas explicitamente autorizadas
                        .requestMatchers("/clientes/interno", "/clientes/interno/**")
                        .access((usuario, contexto) -> new AuthorizationDecision(esInterna(contexto.getRequest())))
                        .requestMatchers(HttpMethod.POST, "/clientes", "/clientes/login").permitAll()
                        .requestMatchers("/actuator/health", "/actuator/info").permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(o -> o.jwt(jwt -> jwt.jwtAuthenticationConverter(converter)))
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .build();
    }

    private boolean esInterna(HttpServletRequest request) {
        var received = Collections.list(request.getHeaders(InternalLink.HEADER));
        return InternalLink.EVENTO_CLIENTE.authenticates(keyEventoCliente, received,
                        request.getMethod(), request.getRequestURI())
                || InternalLink.TICKET_CLIENTE.authenticates(keyTicketCliente, received,
                        request.getMethod(), request.getRequestURI());
    }
}
