package com.projeto.fintrack.config;

import com.projeto.fintrack.security.JwtAuthenticationFilter;
import com.projeto.fintrack.security.RestAccessDeniedHandler;
import com.projeto.fintrack.security.RestAuthenticationEntryPoint;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
@EnableWebSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthFilter;
    private final RestAuthenticationEntryPoint authenticationEntryPoint;
    private final RestAccessDeniedHandler accessDeniedHandler;
    private final UserDetailsService userDetailsService;

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        return http
                // CSRF desligado de propósito: a API é stateless, a
                // credencial é o JWT no cabeçalho (não cookie de
                // sessão), e refresh/logout — as únicas rotas com
                // cookie — conferem o Origin. Ver ADR 0003.
                .csrf(AbstractHttpConfigurer::disable)
                .cors(cors -> {})
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        // Refresh e logout também são públicos: quem renova está
                        // com o acesso expirado, e quem sai pode estar também.
                        // A credencial dessas rotas é o próprio refresh token,
                        // validado no service — e o rate limit cobre o refresh.
                        // Recuperação de senha idem: quem esqueceu a senha não
                        // se autentica; a credencial é o token do link enviado
                        // por e-mail, e o rate limit cobre as duas rotas.
                        .requestMatchers(HttpMethod.POST, "/api/auth/register", "/api/auth/login",
                                "/api/auth/refresh", "/api/auth/logout",
                                "/api/auth/forgot-password", "/api/auth/reset-password").permitAll()
                        // Prévia do convite de compartilhamento: quem
                        // clica no e-mail pode ainda não ter conta. A
                        // credencial é o token do link, e o rate limit
                        // cobre a rota. A lista de convites pendentes
                        // vem antes e continua exigindo sessão — sem
                        // esta ordem, o "*" abaixo a abriria também.
                        .requestMatchers(HttpMethod.GET, "/api/share-invites/pending")
                                .authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/share-invites/*").permitAll()
                        .requestMatchers("/swagger-ui/**", "/api-docs/**", "/swagger-ui.html").permitAll()
                        // Health check e info são públicos de propósito:
                        // quem monitora o deploy (Render, um uptime
                        // checker, a própria pessoa no navegador) não
                        // tem token. A resposta não vaza detalhe interno
                        // porque o show-details fica desligado fora do
                        // perfil dev. Qualquer outro /actuator/** cai no
                        // anyRequest().authenticated() abaixo — e nem
                        // está exposto, ver application.yml.
                        .requestMatchers(HttpMethod.GET,
                                "/actuator/health", "/actuator/health/**", "/actuator/info").permitAll()
                        // O Prometheus local raspa sem token. Esta rota
                        // só existe no perfil dev: em produção o
                        // endpoint não é exposto e responde 404 mesmo
                        // com a permissão aqui (ver ADR 0007).
                        .requestMatchers(HttpMethod.GET, "/actuator/prometheus").permitAll()
                        // Endpoint interno das checagens diárias de alerta:
                        // quem chama é o workflow agendado do GitHub Actions,
                        // sem usuário logado. A credencial é o segredo
                        // compartilhado no cabeçalho X-Internal-Secret,
                        // conferido no controller; sem segredo configurado
                        // no ambiente, a rota responde 404.
                        .requestMatchers(HttpMethod.POST, "/internal/alerts/daily").permitAll()
                        .anyRequest().authenticated()
                )
                .exceptionHandling(e -> e
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .authenticationProvider(authenticationProvider())
                .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class)
                .build();
    }

    @Bean
    public AuthenticationProvider authenticationProvider() {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider();
        provider.setUserDetailsService(userDetailsService);
        provider.setPasswordEncoder(passwordEncoder());
        return provider;
    }

    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration config) throws Exception {
        return config.getAuthenticationManager();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}