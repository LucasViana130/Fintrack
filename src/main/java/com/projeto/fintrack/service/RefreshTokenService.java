package com.projeto.fintrack.service;

import com.projeto.fintrack.domain.entity.RefreshToken;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.exception.InvalidRefreshTokenException;
import com.projeto.fintrack.repository.RefreshTokenRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;

/**
 * Emite, rotaciona e revoga refresh tokens.
 *
 * <p>Como a sessão funciona agora: o JWT de acesso dura pouco (15
 * minutos) e não pode ser revogado — quem tem o token usa até expirar.
 * O refresh token dura mais (7 dias), mas é opaco, guardado no banco
 * só como hash e revogável a qualquer momento. É ele que mantém a
 * pessoa logada sem pedir a senha, e é ele que o logout e a troca de
 * senha derrubam.
 *
 * <p>Rotação: cada uso do refresh token o invalida e emite um novo, na
 * mesma família (a sessão nascida naquele login). Se um token já
 * rotacionado aparecer de novo, alguém copiou o token — a resposta é
 * revogar a família inteira, derrubando também o token mais novo, e
 * obrigar um login novo. É o comportamento recomendado para refresh
 * tokens em cliente público (o navegador não guarda segredo).
 *
 * <p>Limpeza: linhas expiradas/revogadas não são apagadas
 * automaticamente. Elas são o registro que permite detectar reuso, e
 * sem um agendador confiável (a instância gratuita hiberna) uma
 * limpeza periódica seria mais uma peça para quebrar. O volume é de
 * poucas linhas por login; se um dia incomodar, um delete de linhas
 * expiradas há meses resolve.
 */
@Slf4j
@Service
public class RefreshTokenService {

    // 32 bytes aleatórios = 256 bits de entropia, bem acima do que dá
    // para adivinhar por força bruta, mesmo com o rate limit de fora.
    private static final int TOKEN_BYTES = 32;

    private final RefreshTokenRepository refreshTokenRepository;
    private final Clock clock;
    private final long refreshExpirationMillis;
    private final SecureRandom secureRandom = new SecureRandom();

    public RefreshTokenService(
            RefreshTokenRepository refreshTokenRepository,
            Clock clock,
            @Value("${application.security.jwt.refresh-expiration:604800000}")
            long refreshExpirationMillis
    ) {
        this.refreshTokenRepository = refreshTokenRepository;
        this.clock = clock;
        this.refreshExpirationMillis = refreshExpirationMillis;
    }

    /** Resultado de uma rotação: quem é o dono e qual é o token novo. */
    public record RotatedToken(User user, String refreshToken) {
    }

    /**
     * Emite o primeiro refresh token de uma sessão (família nova).
     * Chamado no login. Devolve o valor em claro — a única vez em que
     * ele existe fora do cliente; no banco fica só o hash.
     */
    @Transactional
    public String issueForLogin(User user) {
        return issue(user, UUID.randomUUID().toString());
    }

    /**
     * Valida o token apresentado e rotaciona: revoga o apresentado e
     * emite um novo na mesma família.
     *
     * <p>O {@code noRollbackFor} é essencial: na detecção de reuso nós
     * revogamos a família e <em>depois</em> lançamos a exceção que vira
     * 401. Sem ele, o rollback da transação desfaria a revogação e o
     * token roubado continuaria valendo.
     *
     * @throws InvalidRefreshTokenException se o token é desconhecido,
     *         expirado, revogado ou reusado — sempre a mesma resposta,
     *         sem revelar qual foi o caso
     */
    @Transactional(noRollbackFor = InvalidRefreshTokenException.class)
    public RotatedToken rotate(String presentedToken) {
        RefreshToken stored = refreshTokenRepository.findByTokenHash(hash(presentedToken))
                .orElseThrow(InvalidRefreshTokenException::new);

        LocalDateTime now = now();

        if (stored.getRevokedAt() != null) {
            // Token já rotacionado/revogado apresentado de novo: ou o
            // cliente guardou uma cópia velha, ou o token foi roubado e
            // as duas partes estão usando. Na dúvida, derruba a sessão
            // inteira — o dono legítimo só precisa logar de novo.
            log.warn("Reuso de refresh token revogado detectado para o usuário {}; "
                    + "revogando a família inteira da sessão.", stored.getUser().getId());
            refreshTokenRepository.revokeFamily(stored.getFamilyId(), now);
            throw new InvalidRefreshTokenException();
        }

        if (!stored.getExpiresAt().isAfter(now)) {
            throw new InvalidRefreshTokenException();
        }

        // Rotação: o apresentado morre agora e nasce um novo na mesma
        // família, com a validade renovada a partir de hoje.
        stored.setRevokedAt(now);
        refreshTokenRepository.save(stored);
        String newToken = issue(stored.getUser(), stored.getFamilyId());
        return new RotatedToken(stored.getUser(), newToken);
    }

    /**
     * Logout: revoga a família do token apresentado. Token
     * desconhecido não é erro — logout é idempotente e não pode vazar
     * se aquele token existia.
     */
    @Transactional
    public void revokeFamilyOf(String presentedToken) {
        refreshTokenRepository.findByTokenHash(hash(presentedToken))
                .ifPresent(stored ->
                        refreshTokenRepository.revokeFamily(stored.getFamilyId(), now()));
    }

    /**
     * Revoga todas as sessões do usuário. Chamado na troca de senha:
     * nenhum refresh token antigo continua renovando acesso depois que
     * a senha muda. (Um JWT de acesso já emitido continua valendo até
     * expirar — no máximo 15 minutos — porque JWT não tem revogação;
     * é justamente por isso que ele ficou curto.)
     */
    @Transactional
    public void revokeAllForUser(Long userId) {
        refreshTokenRepository.revokeAllForUser(userId, now());
    }

    private String issue(User user, String familyId) {
        byte[] bytes = new byte[TOKEN_BYTES];
        secureRandom.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);

        refreshTokenRepository.save(RefreshToken.builder()
                .user(user)
                .tokenHash(hash(token))
                .familyId(familyId)
                .expiresAt(now().plus(refreshExpirationMillis,
                        java.time.temporal.ChronoUnit.MILLIS))
                .createdAt(now())
                .build());
        return token;
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock);
    }

    /**
     * SHA-256 em hexadecimal (64 caracteres). Hash rápido aqui é
     * aceitável — diferente de senha, o token já nasce com 256 bits
     * aleatórios, então não há dicionário para atacar; o hash serve
     * para o banco não guardar um valor utilizável.
     */
    static String hash(String token) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(
                    digest.digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            // SHA-256 é obrigatório em qualquer JVM; chegar aqui é erro
            // de ambiente, não de uso.
            throw new IllegalStateException("SHA-256 não disponível nesta JVM.", e);
        }
    }
}
