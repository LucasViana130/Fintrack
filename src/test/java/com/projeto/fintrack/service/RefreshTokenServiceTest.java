package com.projeto.fintrack.service;

import com.projeto.fintrack.domain.entity.RefreshToken;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.exception.InvalidRefreshTokenException;
import com.projeto.fintrack.repository.RefreshTokenRepository;
import com.projeto.fintrack.support.TestFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;

/**
 * Testes do ciclo de vida do refresh token: emissão, rotação, detecção
 * de reuso, expiração e revogação.
 *
 * <p>O repositório é um mock com comportamento de verdade sobre uma
 * lista em memória: salvar, buscar pelo hash e revogar família/usuário
 * mexem nos objetos como o banco faria. Assim o teste exercita a
 * sequência completa (emitir → rotacionar → reusar) sem precisar de
 * PostgreSQL, e continua sendo unitário.
 */
@ExtendWith(MockitoExtension.class)
class RefreshTokenServiceTest {

    private static final long SEVEN_DAYS_MILLIS = Duration.ofDays(7).toMillis();

    // Relógio que o teste avança na mão, para simular expiração sem
    // esperar dias de verdade.
    private static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-12-12T12:00:00Z");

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
    private RefreshTokenRepository repository;

    private final MutableClock clock = new MutableClock();
    private final List<RefreshToken> stored = new ArrayList<>();
    private RefreshTokenService service;
    private User user;

    @BeforeEach
    void setUp() {
        service = new RefreshTokenService(repository, clock, SEVEN_DAYS_MILLIS);
        user = TestFixtures.user(1L);

        // Comportamento de banco sobre a lista: é o que permite testar
        // a sequência de rotações de ponta a ponta neste nível. Os
        // stubs são lenient porque cada teste usa um subconjunto deles
        // (quem só emite não revoga família, por exemplo).
        lenient().when(repository.save(any(RefreshToken.class))).thenAnswer(invocation -> {
            RefreshToken token = invocation.getArgument(0);
            if (!stored.contains(token)) {
                stored.add(token);
            }
            return token;
        });
        lenient().when(repository.findByTokenHash(anyString())).thenAnswer(invocation -> {
            String hash = invocation.getArgument(0);
            return stored.stream()
                    .filter(t -> t.getTokenHash().equals(hash))
                    .findFirst();
        });
        lenient().when(repository.revokeFamily(anyString(), any(LocalDateTime.class)))
                .thenAnswer(invocation -> {
                    String familyId = invocation.getArgument(0);
                    LocalDateTime now = invocation.getArgument(1);
                    int revoked = 0;
                    for (RefreshToken token : stored) {
                        if (token.getFamilyId().equals(familyId)
                                && token.getRevokedAt() == null) {
                            token.setRevokedAt(now);
                            revoked++;
                        }
                    }
                    return revoked;
                });
        lenient().when(repository.revokeAllForUser(anyLong(), any(LocalDateTime.class)))
                .thenAnswer(invocation -> {
                    Long userId = invocation.getArgument(0);
                    LocalDateTime now = invocation.getArgument(1);
                    int revoked = 0;
                    for (RefreshToken token : stored) {
                        if (token.getUser().getId().equals(userId)
                                && token.getRevokedAt() == null) {
                            token.setRevokedAt(now);
                            revoked++;
                        }
                    }
                    return revoked;
                });
    }

    @Test
    @DisplayName("login emite refresh token opaco e guarda só o hash dele")
    void issueForLogin_storesOnlyHash() {
        String token = service.issueForLogin(user);

        // 32 bytes em Base64URL sem padding = 43 caracteres.
        assertThat(token).hasSize(43);
        assertThat(stored).hasSize(1);
        RefreshToken saved = stored.get(0);
        // O banco nunca vê o valor utilizável: só o SHA-256 em hex.
        assertThat(saved.getTokenHash()).isEqualTo(RefreshTokenService.hash(token));
        assertThat(saved.getTokenHash()).isNotEqualTo(token).hasSize(64);
        assertThat(saved.getUser()).isEqualTo(user);
        assertThat(saved.getRevokedAt()).isNull();
        assertThat(saved.getExpiresAt())
                .isEqualTo(LocalDateTime.now(clock).plusDays(7));
    }

    @Test
    @DisplayName("refresh rotaciona: emite token novo na mesma família e o antigo não serve mais")
    void rotate_validToken_issuesNewAndRevokesOld() {
        String first = service.issueForLogin(user);
        String familyId = stored.get(0).getFamilyId();

        RefreshTokenService.RotatedToken rotated = service.rotate(first);

        assertThat(rotated.user()).isEqualTo(user);
        assertThat(rotated.refreshToken()).isNotEqualTo(first);
        assertThat(stored).hasSize(2);
        // Mesma família (é a mesma sessão), antigo revogado, novo válido.
        assertThat(stored).allSatisfy(t -> assertThat(t.getFamilyId()).isEqualTo(familyId));
        assertThat(stored.get(0).getRevokedAt()).isNotNull();
        assertThat(stored.get(1).getRevokedAt()).isNull();

        // E o novo rotaciona de novo normalmente.
        RefreshTokenService.RotatedToken again = service.rotate(rotated.refreshToken());
        assertThat(again.refreshToken()).isNotEqualTo(rotated.refreshToken());
    }

    @Test
    @DisplayName("reuso de token já rotacionado revoga a família inteira, inclusive o token novo")
    void rotate_reusedToken_revokesWholeFamily() {
        String first = service.issueForLogin(user);
        String second = service.rotate(first).refreshToken();

        // Alguém apresenta o token antigo de novo: sinal de cópia/roubo.
        assertThatThrownBy(() -> service.rotate(first))
                .isInstanceOf(InvalidRefreshTokenException.class);

        // Nem o token mais novo, que era legítimo, continua valendo:
        // a sessão inteira caiu e exige login novo.
        assertThat(stored).allSatisfy(t -> assertThat(t.getRevokedAt()).isNotNull());
        assertThatThrownBy(() -> service.rotate(second))
                .isInstanceOf(InvalidRefreshTokenException.class);
    }

    @Test
    @DisplayName("token expirado é recusado")
    void rotate_expiredToken_throws() {
        String token = service.issueForLogin(user);

        clock.advance(Duration.ofDays(7).plusSeconds(1));

        assertThatThrownBy(() -> service.rotate(token))
                .isInstanceOf(InvalidRefreshTokenException.class);
    }

    @Test
    @DisplayName("token desconhecido é recusado com a mesma resposta genérica")
    void rotate_unknownToken_throws() {
        assertThatThrownBy(() -> service.rotate("token-que-nunca-existiu"))
                .isInstanceOf(InvalidRefreshTokenException.class)
                .hasMessage("Sessão expirada. Faça login novamente.");
    }

    @Test
    @DisplayName("logout revoga a família e o token não renova mais")
    void revokeFamilyOf_logout_revokesSession() {
        String first = service.issueForLogin(user);
        String second = service.rotate(first).refreshToken();

        service.revokeFamilyOf(second);

        assertThat(stored).allSatisfy(t -> assertThat(t.getRevokedAt()).isNotNull());
        assertThatThrownBy(() -> service.rotate(second))
                .isInstanceOf(InvalidRefreshTokenException.class);
    }

    @Test
    @DisplayName("logout com token desconhecido não falha (idempotente)")
    void revokeFamilyOf_unknownToken_doesNothing() {
        service.revokeFamilyOf("token-que-nunca-existiu");
        assertThat(stored).isEmpty();
    }

    @Test
    @DisplayName("revogar tudo do usuário derruba todas as famílias dele, e só as dele")
    void revokeAllForUser_revokesEverySessionOfUser() {
        User other = TestFixtures.user(2L);
        String sessionA = service.issueForLogin(user);
        String sessionB = service.issueForLogin(user);
        String otherSession = service.issueForLogin(other);

        // É o que a troca de senha chama.
        service.revokeAllForUser(user.getId());

        assertThatThrownBy(() -> service.rotate(sessionA))
                .isInstanceOf(InvalidRefreshTokenException.class);
        assertThatThrownBy(() -> service.rotate(sessionB))
                .isInstanceOf(InvalidRefreshTokenException.class);
        // A sessão de outro usuário não é afetada.
        assertThat(service.rotate(otherSession).user()).isEqualTo(other);
    }
}
