package com.ticketya.gateway.config;

import com.ticketya.security.JwtPolicy;
import com.ticketya.security.JwtPublicKey;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;


@Configuration
public class JwtConfig {
    @Bean
    public ReactiveJwtDecoder reactiveJwtDecoder(@Value("${ticketya.jwt.public-key-file}") String file) {
        return JwtPolicy.reactiveDecoder(JwtPublicKey.load(file));
    }
}
