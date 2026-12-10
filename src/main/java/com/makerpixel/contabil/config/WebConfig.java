package com.makerpixel.contabil.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Configuration
public class WebConfig implements WebMvcConfigurer {

    private static final List<String> ORIGENS_PADRAO = List.of(
        "https://central-contabil-app.onrender.com",
        "https://mauricio-g-oliveira.github.io",
        "https://app.makerpixeltech.com.br",
        "https://makerpixeltech.com.br",
        "https://www.makerpixeltech.com.br",
        "http://localhost:5173",
        "http://localhost:4173"
    );

    private static final List<String> METODOS_PERMITIDOS = List.of(
        "GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"
    );

    @Value("${cors.allowed-origins:}")
    private String allowedOrigins;

    List<String> resolverOrigensPermitidas() {
        Set<String> origens = new LinkedHashSet<>(ORIGENS_PADRAO);
        if (allowedOrigins != null && !allowedOrigins.isBlank()) {
            Arrays.stream(allowedOrigins.split(","))
                .map(s -> s.replaceAll("\\s+", ""))
                .filter(s -> !s.isEmpty())
                .forEach(origens::add);
        }
        return List.copyOf(origens);
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/**")
            .allowedOriginPatterns(resolverOrigensPermitidas().toArray(String[]::new))
            .allowedMethods(METODOS_PERMITIDOS.toArray(String[]::new))
            .allowedHeaders("*")
            .allowCredentials(true)
            .maxAge(1800);
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOriginPatterns(resolverOrigensPermitidas());
        config.setAllowedMethods(METODOS_PERMITIDOS);
        config.setAllowedHeaders(List.of("*"));
        config.setAllowCredentials(true);
        config.setMaxAge(1800L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }
}
