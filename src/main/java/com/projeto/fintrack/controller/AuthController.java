package com.projeto.fintrack.controller;

import com.projeto.fintrack.domain.exception.UnauthorizedException;
import com.projeto.fintrack.dto.request.LoginRequest;
import com.projeto.fintrack.dto.request.RegisterRequest;
import com.projeto.fintrack.dto.response.LoginResponse;
import com.projeto.fintrack.dto.response.UserResponse;
import com.projeto.fintrack.security.RefreshTokenCookie;
import com.projeto.fintrack.service.AuthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/auth")
@Tag(name = "Autenticação", description = "Endpoints de registro e login")
public class AuthController {

    private final AuthService authService;
    private final RefreshTokenCookie refreshTokenCookie;
    private final List<String> allowedOrigins;

    public AuthController(
            AuthService authService,
            RefreshTokenCookie refreshTokenCookie,
            @Value("${application.cors.allowed-origins}") List<String> allowedOrigins
    ) {
        this.authService = authService;
        this.refreshTokenCookie = refreshTokenCookie;
        this.allowedOrigins = allowedOrigins;
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Registrar novo usuário")
    public UserResponse register(@Valid @RequestBody RegisterRequest request) {
        return authService.register(request);
    }

    @PostMapping("/login")
    @Operation(summary = "Login: devolve o token de acesso e grava o refresh em cookie httpOnly")
    public ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest request) {
        AuthService.Session session = authService.login(request);
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE,
                        refreshTokenCookie.build(session.refreshToken()).toString())
                .body(session.response());
    }

    // Público de propósito: quem chama está justamente com o token de
    // acesso expirado. A credencial aqui é o cookie de refresh,
    // validado (e rotacionado) no service. Sem corpo: o token não
    // passa mais pelo JavaScript.
    @PostMapping("/refresh")
    @Operation(summary = "Renovar a sessão pelo cookie de refresh (rotação)")
    public ResponseEntity<LoginResponse> refresh(HttpServletRequest request) {
        checkOrigin(request);
        AuthService.Session session =
                authService.refresh(refreshTokenCookie.read(request).orElse(null));
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE,
                        refreshTokenCookie.build(session.refreshToken()).toString())
                .body(session.response());
    }

    @PostMapping("/logout")
    @Operation(summary = "Encerrar a sessão revogando o refresh e apagando o cookie")
    public ResponseEntity<Void> logout(HttpServletRequest request) {
        checkOrigin(request);
        authService.logout(refreshTokenCookie.read(request).orElse(null));
        // Apaga o cookie mesmo se ele nem existia: logout é idempotente
        // e o navegador sai daqui sem resíduo da sessão.
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, refreshTokenCookie.cleared().toString())
                .build();
    }

    /**
     * Proteção contra CSRF das rotas que leem o cookie.
     *
     * <p>Com {@code SameSite=None} (obrigatório entre Vercel e Render),
     * o navegador anexa o cookie também a POSTs disparados por outros
     * sites. O estrago possível aqui é pequeno — refresh só emite
     * tokens para o próprio navegador e o pior caso do logout é
     * derrubar a sessão da pessoa — mas a conferência é simples:
     * navegador sempre manda {@code Origin} em POST cross-site, então
     * origem fora da lista do CORS é recusada. Sem {@code Origin}
     * (cliente não-navegador, como a suíte E2E de API) a chamada passa:
     * CSRF é um ataque de navegador, e quem chama fora dele já
     * precisaria ter o cookie em mãos.
     */
    private void checkOrigin(HttpServletRequest request) {
        String origin = request.getHeader(HttpHeaders.ORIGIN);
        if (origin != null && !allowedOrigins.contains(origin)) {
            throw new UnauthorizedException("Origem não permitida.");
        }
    }
}
