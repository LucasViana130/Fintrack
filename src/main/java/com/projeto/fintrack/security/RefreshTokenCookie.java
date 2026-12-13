package com.projeto.fintrack.security;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Locale;
import java.util.Optional;

/**
 * O cookie que carrega o refresh token entre o navegador e a API.
 *
 * <p>Por que cookie, e não mais o corpo da resposta guardado em
 * {@code localStorage}: cookie {@code httpOnly} é invisível para o
 * JavaScript da página, então um XSS não consegue ler o refresh token
 * e levá-lo embora para usar depois. O token de acesso continua no
 * {@code localStorage} do frontend — ele dura 15 minutos e o estrago
 * de um vazamento é limitado pela validade curta.
 *
 * <p>Front e API vivem em domínios diferentes em produção (Vercel e
 * Render), então o cookie é cross-site: só viaja com
 * {@code SameSite=None} + {@code Secure}. Esse é o padrão aqui. Em
 * desenvolvimento local (http, sem TLS) o perfil dev troca para
 * {@code Lax} sem {@code Secure} — ver application-dev.yml. As duas
 * propriedades também aceitam variável de ambiente
 * ({@code REFRESH_COOKIE_SAME_SITE} e {@code REFRESH_COOKIE_SECURE}).
 *
 * <p>{@code Path=/api/auth} limita o cookie às rotas de autenticação:
 * ele não acompanha as chamadas comuns da API, que se autenticam com
 * o Bearer. Menos exposição, mesmo comportamento.
 */
@Component
public class RefreshTokenCookie {

    public static final String NAME = "fintrack_refresh";
    public static final String PATH = "/api/auth";

    private final String sameSite;
    private final boolean secure;
    private final Duration maxAge;

    public RefreshTokenCookie(
            @Value("${application.security.refresh-cookie.same-site:None}") String sameSite,
            @Value("${application.security.refresh-cookie.secure:true}") boolean secure,
            @Value("${application.security.jwt.refresh-expiration:604800000}")
            long refreshExpirationMillis
    ) {
        this.sameSite = normalizeSameSite(sameSite);
        // SameSite=None sem Secure é rejeitado pelo navegador: o cookie
        // simplesmente não seria gravado e a sessão cairia a cada 15
        // minutos sem erro visível. Falhar na subida é melhor.
        if ("None".equals(this.sameSite) && !secure) {
            throw new IllegalStateException(
                    "Cookie de refresh com SameSite=None exige Secure=true.");
        }
        this.secure = secure;
        // O cookie vive o mesmo tempo que o token dentro dele: expirar
        // antes derrubaria a sessão à toa; viver mais só guardaria um
        // token morto no navegador.
        this.maxAge = Duration.ofMillis(refreshExpirationMillis);
    }

    /** Cookie com o refresh token recém-emitido (login ou rotação). */
    public ResponseCookie build(String refreshToken) {
        return base(refreshToken).maxAge(maxAge).build();
    }

    /**
     * Cookie vazio que apaga o atual no logout. Precisa repetir os
     * mesmos atributos (nome, Path, SameSite, Secure): o navegador só
     * substitui o cookie se eles casarem.
     */
    public ResponseCookie cleared() {
        return base("").maxAge(Duration.ZERO).build();
    }

    /** O refresh token apresentado na requisição, se houver. */
    public Optional<String> read(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return Optional.empty();
        }
        for (Cookie cookie : cookies) {
            if (NAME.equals(cookie.getName())
                    && cookie.getValue() != null
                    && !cookie.getValue().isBlank()) {
                return Optional.of(cookie.getValue());
            }
        }
        return Optional.empty();
    }

    private ResponseCookie.ResponseCookieBuilder base(String value) {
        return ResponseCookie.from(NAME, value)
                .httpOnly(true)
                .secure(secure)
                .sameSite(sameSite)
                .path(PATH);
    }

    private static String normalizeSameSite(String value) {
        String normalized = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "lax" -> "Lax";
            case "strict" -> "Strict";
            case "none" -> "None";
            default -> throw new IllegalStateException(
                    "SameSite do cookie de refresh inválido: " + value);
        };
    }
}
