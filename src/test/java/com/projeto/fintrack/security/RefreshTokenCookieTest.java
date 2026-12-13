package com.projeto.fintrack.security;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseCookie;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Testes do cookie de refresh: os atributos são o coração da mudança
 * (httpOnly fora do alcance do JavaScript, cross-site em produção,
 * Path restrito às rotas de autenticação).
 */
class RefreshTokenCookieTest {

    // 604800000 ms = 7 dias, a validade padrão do refresh token.
    private static final long SETE_DIAS_MS = 604_800_000L;

    @Test
    @DisplayName("padrão de produção: httpOnly, Secure, SameSite=None, Path=/api/auth, 7 dias")
    void build_productionDefaults_setsCrossSiteHttpOnlyCookie() {
        RefreshTokenCookie cookie = new RefreshTokenCookie("None", true, SETE_DIAS_MS);

        ResponseCookie built = cookie.build("token-opaco");

        assertThat(built.getName()).isEqualTo("fintrack_refresh");
        assertThat(built.getValue()).isEqualTo("token-opaco");
        assertThat(built.isHttpOnly()).isTrue();
        assertThat(built.isSecure()).isTrue();
        assertThat(built.getSameSite()).isEqualTo("None");
        assertThat(built.getPath()).isEqualTo("/api/auth");
        assertThat(built.getMaxAge().toDays()).isEqualTo(7);
    }

    @Test
    @DisplayName("dev local: Lax sem Secure, para o navegador aceitar em http://localhost")
    void build_devSettings_setsLaxInsecureCookie() {
        RefreshTokenCookie cookie = new RefreshTokenCookie("Lax", false, SETE_DIAS_MS);

        ResponseCookie built = cookie.build("token-opaco");

        assertThat(built.isHttpOnly()).isTrue();
        assertThat(built.isSecure()).isFalse();
        assertThat(built.getSameSite()).isEqualTo("Lax");
    }

    @Test
    @DisplayName("limpeza repete os atributos com Max-Age zero, senão o navegador não apaga")
    void cleared_repeatsAttributesWithZeroMaxAge() {
        RefreshTokenCookie cookie = new RefreshTokenCookie("None", true, SETE_DIAS_MS);

        ResponseCookie cleared = cookie.cleared();

        assertThat(cleared.getValue()).isEmpty();
        assertThat(cleared.getMaxAge().toSeconds()).isZero();
        assertThat(cleared.isHttpOnly()).isTrue();
        assertThat(cleared.isSecure()).isTrue();
        assertThat(cleared.getSameSite()).isEqualTo("None");
        assertThat(cleared.getPath()).isEqualTo("/api/auth");
    }

    @Test
    @DisplayName("lê só o cookie de refresh, ignorando os outros e valor em branco")
    void read_returnsOnlyRefreshCookieValue() {
        RefreshTokenCookie cookie = new RefreshTokenCookie("None", true, SETE_DIAS_MS);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(
                new Cookie("outro", "valor"),
                new Cookie(RefreshTokenCookie.NAME, "token-do-cookie"));

        assertThat(cookie.read(request)).contains("token-do-cookie");

        MockHttpServletRequest semCookie = new MockHttpServletRequest();
        assertThat(cookie.read(semCookie)).isEmpty();

        MockHttpServletRequest emBranco = new MockHttpServletRequest();
        emBranco.setCookies(new Cookie(RefreshTokenCookie.NAME, " "));
        assertThat(cookie.read(emBranco)).isEmpty();
    }

    @Test
    @DisplayName("SameSite=None sem Secure é recusado na construção, não em silêncio no navegador")
    void constructor_noneWithoutSecure_failsFast() {
        assertThatThrownBy(() -> new RefreshTokenCookie("None", false, SETE_DIAS_MS))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new RefreshTokenCookie("Qualquer", true, SETE_DIAS_MS))
                .isInstanceOf(IllegalStateException.class);
    }
}
