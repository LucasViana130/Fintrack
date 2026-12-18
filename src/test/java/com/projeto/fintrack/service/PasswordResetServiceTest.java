package com.projeto.fintrack.service;

import com.projeto.fintrack.domain.entity.PasswordResetToken;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.exception.BusinessException;
import com.projeto.fintrack.repository.PasswordResetTokenRepository;
import com.projeto.fintrack.repository.UserRepository;
import com.projeto.fintrack.support.TestFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Testes da recuperação de senha: pedido genérico, token só como hash,
 * uso único, expiração, invalidação do link anterior, limite de
 * e-mails por conta e revogação das sessões ao redefinir.
 *
 * <p>Como no teste do refresh token, o repositório é um mock com
 * comportamento de verdade sobre uma lista em memória, e o remetente
 * de e-mail é um mock: nenhum e-mail de verdade sai daqui, mas o link
 * que iria no e-mail é capturado para exercitar o fluxo inteiro
 * (pedir → abrir o link → trocar a senha).
 */
@ExtendWith(MockitoExtension.class)
class PasswordResetServiceTest {

    // Relógio que o teste avança na mão, para simular a expiração de
    // 1 hora sem esperar de verdade.
    private static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-12-13T12:00:00Z");

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("America/Sao_Paulo");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }

    @Mock
    private UserRepository userRepository;

    @Mock
    private PasswordResetTokenRepository tokenRepository;

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private RefreshTokenService refreshTokenService;

    @Mock
    private BrevoEmailSender emailSender;

    private final MutableClock clock = new MutableClock();
    private final List<PasswordResetToken> stored = new ArrayList<>();
    private PasswordResetService service;
    private User user;

    @BeforeEach
    void setUp() {
        service = new PasswordResetService(
                userRepository, tokenRepository, passwordEncoder,
                refreshTokenService, emailSender, clock,
                60, 3, "https://fintrack-web-rosy.vercel.app");
        user = TestFixtures.user(1L);

        // Repositório em memória: salvar, buscar pelo hash, invalidar
        // os não usados e contar os recentes mexem na lista como o
        // banco faria.
        lenient().when(tokenRepository.save(any(PasswordResetToken.class)))
                .thenAnswer(invocation -> {
                    PasswordResetToken token = invocation.getArgument(0);
                    if (!stored.contains(token)) {
                        stored.add(token);
                    }
                    return token;
                });
        lenient().when(tokenRepository.findByTokenHash(anyString()))
                .thenAnswer(invocation -> stored.stream()
                        .filter(t -> t.getTokenHash().equals(invocation.getArgument(0)))
                        .findFirst());
        lenient().when(tokenRepository.invalidateUnusedForUser(anyLong(), any()))
                .thenAnswer(invocation -> {
                    Long userId = invocation.getArgument(0);
                    LocalDateTime now = invocation.getArgument(1);
                    int count = 0;
                    for (PasswordResetToken token : stored) {
                        if (token.getUser().getId().equals(userId)
                                && token.getUsedAt() == null) {
                            token.setUsedAt(now);
                            count++;
                        }
                    }
                    return count;
                });
        lenient().when(tokenRepository.countByUserIdAndCreatedAtAfter(anyLong(), any()))
                .thenAnswer(invocation -> {
                    Long userId = invocation.getArgument(0);
                    LocalDateTime since = invocation.getArgument(1);
                    return stored.stream()
                            .filter(t -> t.getUser().getId().equals(userId)
                                    && t.getCreatedAt().isAfter(since))
                            .count();
                });
    }

    // Pede a recuperação e devolve o token em claro extraído do link
    // que iria no e-mail — o único lugar onde ele existe.
    private String requestAndCaptureToken() {
        // Limpa as verificações anteriores para o verify abaixo olhar
        // só para o envio deste pedido.
        clearInvocations(emailSender);
        ArgumentCaptor<String> link = ArgumentCaptor.forClass(String.class);
        service.forgotPassword(user.getEmail());
        verify(emailSender).sendPasswordReset(
                eq(user.getEmail()), eq(user.getName()), link.capture());
        assertThat(link.getValue())
                .startsWith("https://fintrack-web-rosy.vercel.app/reset-password?token=");
        return link.getValue().substring(link.getValue().indexOf("token=") + 6);
    }

    @Test
    @DisplayName("pedido para e-mail cadastrado envia link e guarda só o hash")
    void forgotPassword_existingEmail_sendsLinkAndStoresOnlyHash() {
        when(userRepository.findByEmailIgnoreCase(user.getEmail()))
                .thenReturn(Optional.of(user));

        String token = requestAndCaptureToken();

        assertThat(stored).hasSize(1);
        PasswordResetToken saved = stored.get(0);
        // No banco, só o hash: o valor do link não aparece em campo
        // nenhum da linha guardada.
        assertThat(saved.getTokenHash()).isEqualTo(RefreshTokenService.hash(token));
        assertThat(saved.getTokenHash()).isNotEqualTo(token);
        assertThat(saved.getUsedAt()).isNull();
        // Validade de 1 hora a partir do pedido.
        assertThat(saved.getExpiresAt())
                .isEqualTo(saved.getCreatedAt().plusHours(1));
    }

    @Test
    @DisplayName("pedido para e-mail desconhecido não envia nada nem grava token")
    void forgotPassword_unknownEmail_sendsNothing() {
        when(userRepository.findByEmailIgnoreCase("ninguem@teste.example.com"))
                .thenReturn(Optional.empty());

        // Sem exceção e sem efeito colateral: a resposta do endpoint é
        // a mesma mensagem genérica dos dois casos.
        service.forgotPassword("ninguem@teste.example.com");

        assertThat(stored).isEmpty();
        verify(emailSender, never()).sendPasswordReset(anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("pedido novo invalida o link anterior")
    void forgotPassword_secondRequest_invalidatesPreviousToken() {
        when(userRepository.findByEmailIgnoreCase(user.getEmail()))
                .thenReturn(Optional.of(user));

        String firstToken = requestAndCaptureToken();
        String secondToken = requestAndCaptureToken();

        assertThat(secondToken).isNotEqualTo(firstToken);
        assertThat(stored).hasSize(2);
        assertThat(stored.get(0).getUsedAt()).isNotNull();
        assertThat(stored.get(1).getUsedAt()).isNull();

        // O link antigo não troca mais a senha.
        assertThatThrownBy(() -> service.resetPassword(firstToken, "nova-senha-123"))
                .isInstanceOf(BusinessException.class)
                .hasMessage(PasswordResetService.INVALID_TOKEN_MESSAGE);
    }

    @Test
    @DisplayName("acima do teto de e-mails por hora, o pedido é ignorado em silêncio")
    void forgotPassword_overEmailLimit_ignoresSilently() {
        when(userRepository.findByEmailIgnoreCase(user.getEmail()))
                .thenReturn(Optional.of(user));

        // Três pedidos na mesma hora: todos enviam.
        requestAndCaptureToken();
        requestAndCaptureToken();
        requestAndCaptureToken();
        assertThat(stored).hasSize(3);

        // O quarto não gera token novo nem e-mail — e não lança erro,
        // para a resposta continuar genérica. O último link válido
        // continua valendo (não foi invalidado).
        service.forgotPassword(user.getEmail());
        assertThat(stored).hasSize(3);
        assertThat(stored.get(2).getUsedAt()).isNull();

        // Passada a hora, volta a enviar.
        clock.advance(Duration.ofHours(1).plusMinutes(1));
        service.forgotPassword(user.getEmail());
        assertThat(stored).hasSize(4);
    }

    @Test
    @DisplayName("redefinir troca a senha, consome o token e revoga as sessões")
    void resetPassword_validToken_changesPasswordAndRevokesSessions() {
        when(userRepository.findByEmailIgnoreCase(user.getEmail()))
                .thenReturn(Optional.of(user));
        when(passwordEncoder.encode("nova-senha-123")).thenReturn("hash-da-nova-senha");

        String token = requestAndCaptureToken();
        service.resetPassword(token, "nova-senha-123");

        assertThat(user.getPassword()).isEqualTo("hash-da-nova-senha");
        assertThat(stored.get(0).getUsedAt()).isNotNull();
        verify(refreshTokenService).revokeAllForUser(user.getId());
    }

    @Test
    @DisplayName("token já usado não redefine de novo")
    void resetPassword_usedToken_rejected() {
        when(userRepository.findByEmailIgnoreCase(user.getEmail()))
                .thenReturn(Optional.of(user));
        when(passwordEncoder.encode(anyString())).thenReturn("hash");

        String token = requestAndCaptureToken();
        service.resetPassword(token, "nova-senha-123");

        assertThatThrownBy(() -> service.resetPassword(token, "outra-senha-456"))
                .isInstanceOf(BusinessException.class)
                .hasMessage(PasswordResetService.INVALID_TOKEN_MESSAGE);
    }

    @Test
    @DisplayName("token expirado é recusado com a mesma mensagem genérica")
    void resetPassword_expiredToken_rejected() {
        when(userRepository.findByEmailIgnoreCase(user.getEmail()))
                .thenReturn(Optional.of(user));

        String token = requestAndCaptureToken();
        clock.advance(Duration.ofHours(1).plusMinutes(1));

        assertThatThrownBy(() -> service.resetPassword(token, "nova-senha-123"))
                .isInstanceOf(BusinessException.class)
                .hasMessage(PasswordResetService.INVALID_TOKEN_MESSAGE);
        verify(refreshTokenService, never()).revokeAllForUser(anyLong());
    }

    @Test
    @DisplayName("token desconhecido é recusado com a mesma mensagem genérica")
    void resetPassword_unknownToken_rejected() {
        assertThatThrownBy(() -> service.resetPassword("token-que-nao-existe", "nova-senha-123"))
                .isInstanceOf(BusinessException.class)
                .hasMessage(PasswordResetService.INVALID_TOKEN_MESSAGE);
    }

    // A URL do front vem de variável de ambiente e pode vir com
    // barra no fim; o link do e-mail não pode sair com barra dupla.
    @ParameterizedTest
    @ValueSource(strings = {"/", "///"})
    @DisplayName("URL do front com barra no fim não gera link com barra dupla")
    void forgotPassword_frontendUrlWithTrailingSlashes_linkHasNoDoubleSlash(String slashes) {
        when(userRepository.findByEmailIgnoreCase(user.getEmail()))
                .thenReturn(Optional.of(user));
        PasswordResetService serviceWithSlashes = new PasswordResetService(
                userRepository, tokenRepository, passwordEncoder,
                refreshTokenService, emailSender, clock,
                60, 3, "https://fintrack-web-rosy.vercel.app" + slashes);

        serviceWithSlashes.forgotPassword(user.getEmail());

        ArgumentCaptor<String> link = ArgumentCaptor.forClass(String.class);
        verify(emailSender).sendPasswordReset(
                eq(user.getEmail()), eq(user.getName()), link.capture());
        assertThat(link.getValue())
                .startsWith("https://fintrack-web-rosy.vercel.app/reset-password?token=")
                .doesNotContain("vercel.app//");
    }
}
