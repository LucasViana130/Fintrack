package com.projeto.fintrack.service;

import com.projeto.fintrack.domain.entity.PasswordResetToken;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.exception.BusinessException;
import com.projeto.fintrack.repository.PasswordResetTokenRepository;
import com.projeto.fintrack.repository.UserRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Base64;

/**
 * Recuperação de senha por e-mail ("esqueci minha senha").
 *
 * <p>O fluxo: {@link #forgotPassword} gera um token opaco, guarda só
 * o hash dele e manda um link para o e-mail cadastrado;
 * {@link #resetPassword} confere o token do link e troca a senha.
 * O desenho segue o mesmo padrão do refresh token (ver
 * {@link RefreshTokenService}): 32 bytes aleatórios, SHA-256 no
 * banco, valor em claro só fora dele — aqui, só no e-mail.
 *
 * <p>Cuidados que valem registro:
 * <ul>
 *   <li><b>Resposta sempre genérica no pedido.</b> Exista a conta ou
 *       não, o endpoint responde a mesma mensagem. Se respondesse
 *       "e-mail não cadastrado", viraria um oráculo para descobrir
 *       quem tem conta no FinTrack testando e-mails.</li>
 *   <li><b>Validade curta e uso único.</b> O link vale 1 hora; usar
 *       (ou pedir outro) invalida o token para sempre.</li>
 *   <li><b>Só o link mais recente vale.</b> Pedir de novo invalida os
 *       anteriores, então um e-mail antigo não continua sendo uma
 *       chave reserva.</li>
 *   <li><b>Limite por e-mail, além do rate limit por IP.</b> O filtro
 *       limita pedidos por IP, mas quem quer encher a caixa de
 *       entrada de outra pessoa troca de IP. Por isso contamos
 *       também quantos links foram emitidos para aquela conta na
 *       última hora; acima do teto, o pedido é ignorado em silêncio
 *       (a resposta continua genérica e o link válido anterior segue
 *       valendo).</li>
 *   <li><b>Redefinir encerra as sessões.</b> Todas as famílias de
 *       refresh são revogadas, como na troca de senha logado: se a
 *       recuperação foi porque alguém entrou na conta, a sessão do
 *       invasor cai junto.</li>
 * </ul>
 */
@Slf4j
@Service
public class PasswordResetService {

    // Mesma entropia do refresh token: 256 bits aleatórios.
    private static final int TOKEN_BYTES = 32;

    // Mensagem única para token desconhecido, expirado ou já usado:
    // quem apresenta o link não precisa saber qual foi o caso.
    static final String INVALID_TOKEN_MESSAGE =
            "Link inválido ou expirado. Solicite um novo link de recuperação.";

    private final UserRepository userRepository;
    private final PasswordResetTokenRepository tokenRepository;
    private final PasswordEncoder passwordEncoder;
    private final RefreshTokenService refreshTokenService;
    private final BrevoEmailSender emailSender;
    private final Clock clock;
    private final Duration tokenValidity;
    private final int maxEmailsPerHour;
    private final String frontendUrl;
    private final SecureRandom secureRandom = new SecureRandom();

    public PasswordResetService(
            UserRepository userRepository,
            PasswordResetTokenRepository tokenRepository,
            PasswordEncoder passwordEncoder,
            RefreshTokenService refreshTokenService,
            BrevoEmailSender emailSender,
            Clock clock,
            @Value("${application.security.password-reset.expiration-minutes:60}")
            long expirationMinutes,
            @Value("${application.security.password-reset.max-emails-per-hour:3}")
            int maxEmailsPerHour,
            @Value("${application.mail.frontend-url:https://fintrack-web-rosy.vercel.app}")
            String frontendUrl
    ) {
        this.userRepository = userRepository;
        this.tokenRepository = tokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.refreshTokenService = refreshTokenService;
        this.emailSender = emailSender;
        this.clock = clock;
        this.tokenValidity = Duration.ofMinutes(expirationMinutes);
        this.maxEmailsPerHour = maxEmailsPerHour;
        // Sem barra no fim, para montar o link sem "//reset-password".
        this.frontendUrl = semBarrasFinais(frontendUrl);
    }

    /**
     * Registra o pedido e, se a conta existir, envia o link. Não
     * devolve nada de propósito: a resposta do endpoint é sempre a
     * mesma mensagem genérica, montada no controller.
     *
     * <p>Transacional porque invalidar os links anteriores é um
     * UPDATE em massa. O e-mail, porém, só sai depois do commit (ver
     * {@link #sendAfterCommit}): mandar o link antes de a transação
     * confirmar criaria a chance de a pessoa clicar num token que
     * ainda não existe no banco — e uma falha de envio nunca desfaz
     * o registro nem vira erro para quem pediu.
     */
    @Transactional
    public void forgotPassword(String email) {
        // A busca ignora maiúsculas/minúsculas e espaços: quem cadastrou
        // "Maria@Exemplo.com" e digita "maria@exemplo.com" está falando
        // da mesma conta.
        userRepository.findByEmailIgnoreCase(email.trim()).ifPresent(user -> {
            LocalDateTime now = now();

            long recent = tokenRepository.countByUserIdAndCreatedAtAfter(
                    user.getId(), now.minusHours(1));
            if (recent >= maxEmailsPerHour) {
                // Silêncio de propósito (resposta genérica), mas com
                // registro: abuso contra uma conta específica precisa
                // ser enxergável no log. Sem o e-mail no log.
                log.warn("Limite de e-mails de recuperação atingido para o usuário {}; "
                        + "pedido ignorado.", user.getId());
                return;
            }

            // Só o link novo vale: os anteriores morrem agora.
            tokenRepository.invalidateUnusedForUser(user.getId(), now);

            byte[] bytes = new byte[TOKEN_BYTES];
            secureRandom.nextBytes(bytes);
            String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);

            tokenRepository.save(PasswordResetToken.builder()
                    .user(user)
                    .tokenHash(RefreshTokenService.hash(token))
                    .expiresAt(now.plus(tokenValidity))
                    .createdAt(now)
                    .build());

            String resetLink = frontendUrl + "/reset-password?token=" + token;
            sendAfterCommit(user.getEmail(), user.getName(), resetLink);
        });
    }

    // Agenda o envio para depois do commit da transação atual. Fora
    // de uma transação (testes unitários, por exemplo), envia na hora.
    private void sendAfterCommit(String email, String name, String resetLink) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            emailSender.sendPasswordReset(email, name, resetLink);
                        }
                    });
        } else {
            emailSender.sendPasswordReset(email, name, resetLink);
        }
    }

    /**
     * Troca a senha a partir do token do link. Token desconhecido,
     * expirado ou já usado recebe sempre o mesmo 400 genérico.
     *
     * <p>Tudo numa transação só: marcar o token como usado, gravar a
     * senha nova e revogar as sessões acontecem juntos ou não
     * acontecem.
     */
    @Transactional
    public void resetPassword(String presentedToken, String newPassword) {
        PasswordResetToken stored = tokenRepository
                .findByTokenHash(RefreshTokenService.hash(presentedToken))
                .orElseThrow(() -> new BusinessException(INVALID_TOKEN_MESSAGE));

        LocalDateTime now = now();
        if (stored.getUsedAt() != null || !stored.getExpiresAt().isAfter(now)) {
            throw new BusinessException(INVALID_TOKEN_MESSAGE);
        }

        User user = stored.getUser();
        user.setPassword(passwordEncoder.encode(newPassword));
        userRepository.save(user);

        stored.setUsedAt(now);
        tokenRepository.save(stored);

        // Quem redefiniu a senha não quer nenhuma sessão antiga viva —
        // inclusive, e principalmente, uma que não seja dela.
        refreshTokenService.revokeAllForUser(user.getId());
        log.info("Senha redefinida via recuperação para o usuário {}; sessões revogadas.",
                user.getId());
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock);
    }

    // Remove as barras do fim da URL sem regex: o padrão "/+$" tem
    // custo super-linear em entradas longas (apontamento do Sonar).
    private static String semBarrasFinais(String url) {
        int fim = url.length();
        while (fim > 0 && url.charAt(fim - 1) == '/') {
            fim--;
        }
        return url.substring(0, fim);
    }
}
