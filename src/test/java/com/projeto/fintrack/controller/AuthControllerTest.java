package com.projeto.fintrack.controller;

import com.projeto.fintrack.domain.exception.InvalidRefreshTokenException;
import com.projeto.fintrack.domain.exception.UnauthorizedException;
import com.projeto.fintrack.dto.request.LoginRequest;
import com.projeto.fintrack.dto.response.LoginResponse;
import com.projeto.fintrack.dto.response.UserResponse;
import com.projeto.fintrack.security.RefreshTokenCookie;
import com.projeto.fintrack.service.AuthService;
import com.projeto.fintrack.service.PasswordResetService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Testes do controller de autenticação no que diz respeito ao cookie:
 * login e refresh gravam o refresh no Set-Cookie (nunca no corpo),
 * logout apaga, e refresh/logout conferem o Origin antes de tocar no
 * cookie (proteção CSRF com SameSite=None).
 */
@ExtendWith(MockitoExtension.class)
class AuthControllerTest {

    private static final String ORIGEM_FRONT = "https://fintrack-web-rosy.vercel.app";

    @Mock
    private AuthService authService;

    @Mock
    private PasswordResetService passwordResetService;

    private AuthController controller;

    @BeforeEach
    void setUp() {
        // Cookie de verdade, com os atributos de produção: é o
        // cabeçalho final que estes testes conferem.
        RefreshTokenCookie cookie = new RefreshTokenCookie("None", true, 604_800_000L);
        controller = new AuthController(authService, passwordResetService, cookie, List.of(ORIGEM_FRONT));
    }

    private AuthService.Session session(String refresh) {
        return new AuthService.Session(
                new LoginResponse("acesso-jwt",
                        new UserResponse(1L, "Lucas", "lucas@teste.example.com", null)),
                refresh);
    }

    private MockHttpServletRequest requestComCookie(String refresh) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(HttpHeaders.ORIGIN, ORIGEM_FRONT);
        if (refresh != null) {
            request.setCookies(new Cookie(RefreshTokenCookie.NAME, refresh));
        }
        return request;
    }

    @Test
    @DisplayName("login grava o refresh no cookie httpOnly e o corpo só leva o acesso")
    void login_setsRefreshCookieAndBodyHasNoRefresh() {
        LoginRequest request = new LoginRequest("lucas@teste.example.com", "minha-senha-123");
        given(authService.login(request)).willReturn(session("refresh-do-login"));

        ResponseEntity<LoginResponse> response = controller.login(request);

        String setCookie = response.getHeaders().getFirst(HttpHeaders.SET_COOKIE);
        assertThat(setCookie)
                .contains("fintrack_refresh=refresh-do-login")
                .contains("HttpOnly")
                .contains("Secure")
                .contains("SameSite=None")
                .contains("Path=/api/auth")
                .contains("Max-Age=604800");
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().token()).isEqualTo("acesso-jwt");
    }

    @Test
    @DisplayName("refresh lê o cookie, rotaciona e grava o cookie novo")
    void refresh_readsCookieAndSetsRotatedCookie() {
        given(authService.refresh("refresh-antigo")).willReturn(session("refresh-novo"));

        ResponseEntity<LoginResponse> response =
                controller.refresh(requestComCookie("refresh-antigo"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getFirst(HttpHeaders.SET_COOKIE))
                .contains("fintrack_refresh=refresh-novo");
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().token()).isEqualTo("acesso-jwt");
    }

    @Test
    @DisplayName("refresh sem cookie propaga o 401 genérico do service")
    void refresh_withoutCookie_propagatesGeneric401() {
        given(authService.refresh(null)).willThrow(new InvalidRefreshTokenException());

        assertThatThrownBy(() -> controller.refresh(requestComCookie(null)))
                .isInstanceOf(InvalidRefreshTokenException.class);
    }

    @Test
    @DisplayName("logout revoga pelo cookie e apaga o cookie na resposta")
    void logout_revokesAndClearsCookie() {
        ResponseEntity<Void> response = controller.logout(requestComCookie("refresh-atual"));

        verify(authService).logout("refresh-atual");
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(response.getHeaders().getFirst(HttpHeaders.SET_COOKIE))
                .contains("fintrack_refresh=;")
                .contains("Max-Age=0")
                .contains("HttpOnly")
                .contains("Path=/api/auth");
    }

    @Test
    @DisplayName("Origin fora da lista é recusado antes de tocar no cookie (CSRF)")
    void refreshAndLogout_foreignOrigin_rejected() {
        MockHttpServletRequest request = requestComCookie("refresh-atual");
        request.removeHeader(HttpHeaders.ORIGIN);
        request.addHeader(HttpHeaders.ORIGIN, "https://site-malicioso.example.com");

        assertThatThrownBy(() -> controller.refresh(request))
                .isInstanceOf(UnauthorizedException.class);
        assertThatThrownBy(() -> controller.logout(request))
                .isInstanceOf(UnauthorizedException.class);
        verify(authService, never()).refresh(org.mockito.ArgumentMatchers.any());
        verify(authService, never()).logout(org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("sem Origin (cliente não-navegador, como o E2E de API) a chamada passa")
    void refresh_withoutOrigin_isAllowed() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(new Cookie(RefreshTokenCookie.NAME, "refresh-antigo"));
        given(authService.refresh("refresh-antigo")).willReturn(session("refresh-novo"));

        assertThat(controller.refresh(request).getStatusCode()).isEqualTo(HttpStatus.OK);
    }
}
