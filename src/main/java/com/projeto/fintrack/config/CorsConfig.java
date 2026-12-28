package com.projeto.fintrack.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

@Configuration
public class CorsConfig {

    @Value("${application.cors.allowed-origins}")
    private List<String> allowedOrigins;

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();

        config.setAllowedOrigins(allowedOrigins);
        // PATCH entra porque trocar o papel de quem tem acesso a uma
        // conta compartilhada é o primeiro endpoint PATCH da API — e
        // método fora desta lista faz o Spring recusar a requisição
        // com 403 "Invalid CORS request" antes de ela chegar ao
        // controller, mesmo vindo de origem permitida.
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("Authorization", "Content-Type", "Accept", "X-Requested-With",
                // Quem chama pode mandar o próprio ID de correlação;
                // sem liberar aqui, o navegador barra a requisição.
                "X-Request-Id"));
        // E o ID que a API devolve só é legível pelo JavaScript do
        // frontend se estiver exposto — cabeçalho de resposta fora da
        // lista padrão do CORS fica invisível para outra origem.
        // Content-Disposition entra pelo mesmo motivo: é dele que o
        // frontend lê o nome do arquivo na exportação em CSV.
        config.setExposedHeaders(List.of("X-Request-Id", "Content-Disposition"));
        config.setAllowCredentials(true);
        config.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }
}
