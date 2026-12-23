package com.projeto.fintrack.service;

import com.projeto.fintrack.domain.entity.Account;
import com.projeto.fintrack.domain.entity.AccountShare;
import com.projeto.fintrack.domain.entity.AccountShareInvite;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.enums.AccountRole;
import com.projeto.fintrack.domain.enums.ShareRole;
import com.projeto.fintrack.domain.exception.BusinessException;
import com.projeto.fintrack.domain.exception.ForbiddenException;
import com.projeto.fintrack.domain.exception.ResourceNotFoundException;
import com.projeto.fintrack.dto.request.ShareInviteRequest;
import com.projeto.fintrack.dto.request.ShareRoleRequest;
import com.projeto.fintrack.dto.response.AcceptInviteResponse;
import com.projeto.fintrack.dto.response.AccountShareInviteResponse;
import com.projeto.fintrack.dto.response.AccountShareMemberResponse;
import com.projeto.fintrack.dto.response.AccountSharingResponse;
import com.projeto.fintrack.dto.response.InviteCreatedResponse;
import com.projeto.fintrack.dto.response.InvitePreviewResponse;
import com.projeto.fintrack.dto.response.PendingInviteResponse;
import com.projeto.fintrack.repository.AccountShareInviteRepository;
import com.projeto.fintrack.repository.AccountShareRepository;
import com.projeto.fintrack.repository.UserRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Locale;

/**
 * Convite, aceite, revogação e saída do compartilhamento de conta.
 *
 * <p>É aqui que o compartilhamento nasce de verdade: até esta fatia,
 * {@code account_shares} só era povoada por teste. O convite segue a
 * mesma receita da recuperação de senha (token opaco de 32 bytes, só
 * o SHA-256 no banco, busca com lock pessimista, e-mail pelo Brevo),
 * com as diferenças conscientes do desenho:
 *
 * <ul>
 *   <li><b>Validade de 7 dias</b>, não 1 hora: convite espera a pessoa
 *       criar conta e voltar. Aceitar exige estar logado com o e-mail
 *       convidado, então um link vazado sozinho não abre a conta.</li>
 *   <li><b>Resposta não é genérica para o dono</b> (ele sabe que
 *       convidou e se o e-mail saiu), mas nunca revela se o e-mail
 *       convidado já tem conta no FinTrack.</li>
 *   <li><b>Tetos antiabuso</b>: 10 pessoas por conta (ativas +
 *       convites pendentes) e 10 convites por dono por dia — convite
 *       dispara e-mail e consome a mesma quota gratuita da
 *       recuperação de senha e dos alertas.</li>
 *   <li><b>Token inválido/expirado/usado/revogado</b> recebe sempre o
 *       mesmo 400 genérico; aceitar logado com e-mail diferente
 *       recebe 403 explicando, porque quem tem o link já sabe que o
 *       convite existe.</li>
 *   <li><b>Revogar/sair não deixa fantasma</b>: o acesso cai na
 *       requisição seguinte (permissão é consultada no banco, nunca
 *       vai no JWT), convites pendentes da pessoa morrem e as regras
 *       recorrentes que ela criou na conta são desativadas. Os
 *       lançamentos já feitos ficam, com a autoria preservada.</li>
 * </ul>
 */
@Slf4j
@Service
public class AccountSharingService {

    // Mesma entropia do refresh token e da recuperação de senha.
    private static final int TOKEN_BYTES = 32;

    // Mensagem única para token desconhecido, expirado, usado ou
    // revogado: quem apresenta o link não precisa saber qual foi.
    static final String INVALID_INVITE_MESSAGE =
            "Convite inválido ou expirado. Peça um novo convite para quem compartilhou a conta.";

    private final AccountAccessService accountAccessService;
    private final AccountShareRepository shareRepository;
    private final AccountShareInviteRepository inviteRepository;
    private final UserRepository userRepository;
    private final UserService userService;
    private final RecurringTransactionService recurringTransactionService;
    private final BrevoEmailSender emailSender;
    private final Clock clock;
    private final Duration inviteValidity;
    private final int maxPeoplePerAccount;
    private final int maxInvitesPerDay;
    private final String frontendUrl;
    private final TransactionTemplate transactionTemplate;
    private final SecureRandom secureRandom = new SecureRandom();

    public AccountSharingService(
            AccountAccessService accountAccessService,
            AccountShareRepository shareRepository,
            AccountShareInviteRepository inviteRepository,
            UserRepository userRepository,
            UserService userService,
            RecurringTransactionService recurringTransactionService,
            BrevoEmailSender emailSender,
            Clock clock,
            PlatformTransactionManager transactionManager,
            @Value("${application.sharing.invite-expiration-days:7}")
            long inviteExpirationDays,
            @Value("${application.sharing.max-people-per-account:10}")
            int maxPeoplePerAccount,
            @Value("${application.sharing.max-invites-per-day:10}")
            int maxInvitesPerDay,
            @Value("${application.mail.frontend-url:https://fintrack-web-rosy.vercel.app}")
            String frontendUrl
    ) {
        this.accountAccessService = accountAccessService;
        this.shareRepository = shareRepository;
        this.inviteRepository = inviteRepository;
        this.userRepository = userRepository;
        this.userService = userService;
        this.recurringTransactionService = recurringTransactionService;
        this.emailSender = emailSender;
        this.clock = clock;
        this.inviteValidity = Duration.ofDays(inviteExpirationDays);
        this.maxPeoplePerAccount = maxPeoplePerAccount;
        this.maxInvitesPerDay = maxInvitesPerDay;
        // Sem barra no fim, para montar o link sem "//accept-invite".
        this.frontendUrl = semBarrasFinais(frontendUrl);
        // Convidar cria o convite numa transação e só depois manda o
        // e-mail, já fora dela: a resposta precisa dizer se o e-mail
        // saiu (emailSent), e mandar o link antes do commit criaria
        // a chance de clicar num token que ainda não existe no banco.
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    /** O que a transação de convidar produziu, antes do envio. */
    private record CreatedInvite(AccountShareInvite invite, String token,
                                 boolean invitedHasAccount) {}

    /**
     * Convida uma pessoa por e-mail para a conta. Só o dono convida:
     * editor/leitor recebem 403, terceiro 404, como no resto.
     */
    public InviteCreatedResponse invite(Long accountId, ShareInviteRequest request) {
        User owner = userService.getAuthenticatedUser();
        CreatedInvite created = transactionTemplate.execute(status -> {
            Account account = accountAccessService.requireOwner(accountId, owner).account();
            requireActiveAccount(account);
            String email = normalizeEmail(request.email());
            if (!email.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) {
                throw new BusinessException("E-mail inválido.");
            }
            validateNewInvite(account, owner, email);
            return createInvite(account, owner, email, request.role());
        });
        return sendInviteEmail(created);
    }

    /** Membros e convites pendentes da conta, para a tela do dono. */
    @Transactional(readOnly = true)
    public AccountSharingResponse listSharing(Long accountId) {
        User owner = userService.getAuthenticatedUser();
        accountAccessService.requireOwner(accountId, owner);

        List<AccountShareMemberResponse> members = shareRepository
                .findByAccountIdWithUser(accountId).stream()
                .map(AccountSharingService::toMemberResponse)
                .toList();
        LocalDateTime now = now();
        List<AccountShareInviteResponse> invites = inviteRepository
                .findByAccountIdAndAcceptedAtIsNullAndRevokedAtIsNullOrderByCreatedAtAsc(accountId)
                .stream()
                // Vencido não é mais convite de verdade: some da tela
                // em vez de o dono reenviar um link morto achando que
                // ele vale. Convidar de novo o mesmo e-mail funciona
                // (o vencido é encerrado na criação do novo).
                .filter(invite -> invite.getExpiresAt().isAfter(now))
                .map(AccountSharingService::toInviteResponse)
                .toList();
        return new AccountSharingResponse(members, invites);
    }

    /** Troca o papel de quem já tem acesso, sem novo convite. */
    @Transactional
    public AccountShareMemberResponse changeRole(Long accountId, Long userId,
                                                 ShareRoleRequest request) {
        User owner = userService.getAuthenticatedUser();
        accountAccessService.requireOwner(accountId, owner);
        AccountShare share = requireShare(accountId, userId);
        share.setRole(request.role());
        return toMemberResponse(shareRepository.save(share));
    }

    /**
     * Revoga o acesso de um convidado. A linha some, as regras
     * recorrentes que ele criou na conta param de gerar e nenhum
     * link antigo ressuscita o acesso.
     */
    @Transactional
    public void revoke(Long accountId, Long userId) {
        User owner = userService.getAuthenticatedUser();
        accountAccessService.requireOwner(accountId, owner);
        AccountShare share = requireShare(accountId, userId);
        endAccess(accountId, share);
        log.info("Acesso revogado: usuário {} saiu da conta {} por decisão do dono.",
                userId, accountId);
    }

    /** O próprio convidado sai do compartilhamento quando quiser. */
    @Transactional
    public void leave(Long accountId) {
        User user = userService.getAuthenticatedUser();
        AccountAccessService.AccountAccess access = accountAccessService
                .requireAccess(accountId, user, AccountRole.VIEWER);
        if (access.role() == AccountRole.OWNER) {
            throw new ForbiddenException(
                    "O dono não sai da própria conta; desative a conta ou revogue os convidados.");
        }
        AccountShare share = requireShare(accountId, user.getId());
        endAccess(accountId, share);
        log.info("Usuário {} saiu do compartilhamento da conta {}.",
                user.getId(), accountId);
    }

    /**
     * Reenvia o convite: token novo, validade nova, e o link anterior
     * morre — mesmo princípio da recuperação de senha.
     */
    public InviteCreatedResponse resendInvite(Long accountId, Long inviteId) {
        User owner = userService.getAuthenticatedUser();
        CreatedInvite created = transactionTemplate.execute(status -> {
            Account account = accountAccessService.requireOwner(accountId, owner).account();
            requireActiveAccount(account);
            AccountShareInvite pending = requirePendingInvite(accountId, inviteId);
            requireDailyLimit(owner);
            // O anterior morre antes de o novo nascer: o índice
            // parcial só aceita um pendente por conta+e-mail.
            pending.setRevokedAt(now());
            inviteRepository.saveAndFlush(pending);
            return createInvite(account, owner, pending.getInvitedEmail(), pending.getRole());
        });
        return sendInviteEmail(created);
    }

    /** Cancela um convite pendente: o link para de funcionar. */
    @Transactional
    public void cancelInvite(Long accountId, Long inviteId) {
        User owner = userService.getAuthenticatedUser();
        accountAccessService.requireOwner(accountId, owner);
        AccountShareInvite pending = requirePendingInvite(accountId, inviteId);
        pending.setRevokedAt(now());
        inviteRepository.save(pending);
    }

    /**
     * Prévia pública do convite pelo link. Token desconhecido,
     * expirado, usado ou revogado: o mesmo 400 genérico.
     */
    @Transactional(readOnly = true)
    public InvitePreviewResponse preview(String presentedToken) {
        AccountShareInvite invite = inviteRepository
                .findByTokenHashForPreview(RefreshTokenService.hash(presentedToken))
                .orElseThrow(() -> new BusinessException(INVALID_INVITE_MESSAGE));
        requireUsable(invite);
        return new InvitePreviewResponse(
                invite.getAccount().getName(),
                invite.getInvitedBy().getName(),
                invite.getRole(),
                maskEmail(invite.getInvitedEmail()),
                invite.getExpiresAt());
    }

    /** Aceita o convite pelo link, logado com o e-mail convidado. */
    @Transactional
    public AcceptInviteResponse acceptByToken(String presentedToken) {
        User user = userService.getAuthenticatedUser();
        AccountShareInvite invite = requireValidInviteByToken(presentedToken);
        return accept(invite, user);
    }

    /** Convites pendentes para o meu e-mail, para aceitar no app. */
    @Transactional(readOnly = true)
    public List<PendingInviteResponse> listPendingForMe() {
        User user = userService.getAuthenticatedUser();
        return inviteRepository
                .findPendingForEmail(normalizeEmail(user.getEmail()), now())
                .stream()
                .map(invite -> new PendingInviteResponse(
                        invite.getId(),
                        invite.getAccount().getId(),
                        invite.getAccount().getName(),
                        invite.getInvitedBy().getName(),
                        invite.getRole(),
                        invite.getExpiresAt()))
                .toList();
    }

    /** Aceita um convite da lista de pendentes, sem precisar do link. */
    @Transactional
    public AcceptInviteResponse acceptPending(Long inviteId) {
        User user = userService.getAuthenticatedUser();
        AccountShareInvite invite = inviteRepository.findByIdForUpdate(inviteId)
                .orElseThrow(() -> new ResourceNotFoundException("Convite", inviteId));
        // Convite de outra pessoa é indistinguível de inexistente:
        // a lista de pendentes só mostra os do próprio e-mail.
        if (!invite.getInvitedEmail().equals(normalizeEmail(user.getEmail()))) {
            throw new ResourceNotFoundException("Convite", inviteId);
        }
        requireUsable(invite);
        return accept(invite, user);
    }

    /** Recusa um convite da lista de pendentes. */
    @Transactional
    public void declinePending(Long inviteId) {
        User user = userService.getAuthenticatedUser();
        AccountShareInvite invite = inviteRepository.findByIdForUpdate(inviteId)
                .orElseThrow(() -> new ResourceNotFoundException("Convite", inviteId));
        if (!invite.getInvitedEmail().equals(normalizeEmail(user.getEmail()))
                || invite.getAcceptedAt() != null || invite.getRevokedAt() != null) {
            throw new ResourceNotFoundException("Convite", inviteId);
        }
        invite.setRevokedAt(now());
        inviteRepository.save(invite);
    }

    // ---- internos --------------------------------------------------

    private void validateNewInvite(Account account, User owner, String email) {
        if (email.equals(normalizeEmail(owner.getEmail()))) {
            throw new BusinessException("Você já é o dono desta conta.");
        }
        // Quem já tem acesso não recebe convite de novo: trocar o
        // papel é o caminho. A resposta não diz se o e-mail tem conta
        // no FinTrack, só que o acesso já existe nesta conta — o que
        // o dono já vê na própria tela de compartilhamento.
        userRepository.findByEmailIgnoreCase(email).ifPresent(invited -> {
            if (shareRepository.findByAccountIdAndUserId(account.getId(), invited.getId())
                    .isPresent()) {
                throw new BusinessException("Esta pessoa já tem acesso a esta conta.");
            }
        });
        inviteRepository
                .findByAccountIdAndInvitedEmailAndAcceptedAtIsNullAndRevokedAtIsNull(
                        account.getId(), email)
                .ifPresent(pending -> {
                    if (pending.getExpiresAt().isAfter(now())) {
                        throw new BusinessException(
                                "Já existe um convite pendente para este e-mail. "
                                        + "Reenvie ou cancele o convite atual.");
                    }
                    // Vencido: encerra para o índice parcial liberar o
                    // novo convite para o mesmo e-mail.
                    pending.setRevokedAt(now());
                    inviteRepository.saveAndFlush(pending);
                });
        long people = shareRepository.countByAccountId(account.getId())
                + inviteRepository.countByAccountIdAndAcceptedAtIsNullAndRevokedAtIsNull(
                        account.getId());
        if (people >= maxPeoplePerAccount) {
            throw new BusinessException(
                    "Esta conta já atingiu o limite de " + maxPeoplePerAccount
                            + " pessoas compartilhadas.");
        }
        requireDailyLimit(owner);
    }

    private void requireDailyLimit(User owner) {
        long today = inviteRepository.countByInvitedByIdAndCreatedAtAfter(
                owner.getId(), now().minusDays(1));
        if (today >= maxInvitesPerDay) {
            throw new BusinessException(
                    "Limite de convites por dia atingido. Tente novamente amanhã.");
        }
    }

    private CreatedInvite createInvite(Account account, User owner,
                                       String email, ShareRole role) {
        byte[] bytes = new byte[TOKEN_BYTES];
        secureRandom.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        LocalDateTime now = now();
        AccountShareInvite invite = inviteRepository.save(AccountShareInvite.builder()
                .account(account)
                .invitedEmail(email)
                .role(role)
                .tokenHash(RefreshTokenService.hash(token))
                .expiresAt(now.plus(inviteValidity))
                .invitedBy(owner)
                .createdAt(now)
                .build());
        boolean hasAccount = userRepository.existsByEmailIgnoreCase(email);
        return new CreatedInvite(invite, token, hasAccount);
    }

    // Fora da transação de criação (ver o construtor): o convite já
    // está gravado quando o e-mail sai, e a resposta diz se ele saiu.
    private InviteCreatedResponse sendInviteEmail(CreatedInvite created) {
        AccountShareInvite invite = created.invite();
        String link = frontendUrl + "/accept-invite?token=" + created.token();
        boolean emailSent = emailSender.sendAccountShareInvite(
                invite.getInvitedEmail(),
                invite.getInvitedBy().getName(),
                invite.getAccount().getName(),
                invite.getRole() == ShareRole.EDITOR ? "edição" : "leitura",
                link,
                created.invitedHasAccount());
        return new InviteCreatedResponse(
                invite.getId(), invite.getInvitedEmail(), invite.getRole(),
                invite.getExpiresAt(), emailSent);
    }

    private AcceptInviteResponse accept(AccountShareInvite invite, User user) {
        if (!invite.getInvitedEmail().equals(normalizeEmail(user.getEmail()))) {
            // Quem tem o link já sabe que o convite existe, então a
            // resposta pode explicar: o problema é a conta logada.
            throw new ForbiddenException(
                    "Este convite foi enviado para outro e-mail. "
                            + "Entre com o e-mail convidado para aceitar.");
        }
        Account account = invite.getAccount();
        if (account.getUser().getId().equals(user.getId())) {
            throw new BusinessException("Você já é o dono desta conta.");
        }
        if (shareRepository.findByAccountIdAndUserId(account.getId(), user.getId())
                .isPresent()) {
            throw new BusinessException("Você já tem acesso a esta conta.");
        }
        shareRepository.save(AccountShare.builder()
                .account(account)
                .user(user)
                .role(invite.getRole())
                .build());
        invite.setAcceptedAt(now());
        inviteRepository.save(invite);
        log.info("Convite aceito: usuário {} entrou na conta {} como {}.",
                user.getId(), account.getId(), invite.getRole());
        return new AcceptInviteResponse(account.getId(), account.getName(), invite.getRole());
    }

    // Revogar e sair fazem a mesma limpeza; só muda quem pediu.
    private void endAccess(Long accountId, AccountShare share) {
        User guest = share.getUser();
        shareRepository.delete(share);
        // Flush antes dos UPDATEs em massa abaixo: eles limpam o
        // contexto de persistência (clearAutomatically) e um delete
        // ainda não enviado ao banco se perderia no caminho — a
        // revogação pareceria feita, mas o acesso continuaria lá.
        shareRepository.flush();
        // Sem isto, as regras do ex-convidado continuariam gerando
        // lançamento na conta do dono para sempre.
        recurringTransactionService.deactivateRulesCreatedByGuest(accountId, guest.getId());
        inviteRepository.revokePendingForAccountAndEmail(
                accountId, normalizeEmail(guest.getEmail()), now());
    }

    private AccountShare requireShare(Long accountId, Long userId) {
        return shareRepository.findByAccountIdAndUserId(accountId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Compartilhamento", userId));
    }

    private AccountShareInvite requirePendingInvite(Long accountId, Long inviteId) {
        AccountShareInvite invite = inviteRepository.findById(inviteId)
                .filter(found -> found.getAccount().getId().equals(accountId))
                .filter(found -> found.getAcceptedAt() == null
                        && found.getRevokedAt() == null)
                .orElseThrow(() -> new ResourceNotFoundException("Convite", inviteId));
        return invite;
    }

    private AccountShareInvite requireValidInviteByToken(String presentedToken) {
        AccountShareInvite invite = inviteRepository
                .findByTokenHash(RefreshTokenService.hash(presentedToken))
                .orElseThrow(() -> new BusinessException(INVALID_INVITE_MESSAGE));
        requireUsable(invite);
        return invite;
    }

    private void requireUsable(AccountShareInvite invite) {
        if (invite.getAcceptedAt() != null || invite.getRevokedAt() != null
                || !invite.getExpiresAt().isAfter(now())
                || !Boolean.TRUE.equals(invite.getAccount().getActive())) {
            throw new BusinessException(INVALID_INVITE_MESSAGE);
        }
    }

    private void requireActiveAccount(Account account) {
        if (!Boolean.TRUE.equals(account.getActive())) {
            throw new BusinessException(
                    "Conta desativada não pode ser compartilhada.");
        }
    }

    private static AccountShareMemberResponse toMemberResponse(AccountShare share) {
        return new AccountShareMemberResponse(
                share.getUser().getId(),
                share.getUser().getName(),
                share.getUser().getEmail(),
                share.getRole(),
                share.getCreatedAt());
    }

    private static AccountShareInviteResponse toInviteResponse(AccountShareInvite invite) {
        return new AccountShareInviteResponse(
                invite.getId(), invite.getInvitedEmail(), invite.getRole(),
                invite.getExpiresAt(), invite.getCreatedAt());
    }

    // E-mail é identidade sem caixa: convite, aceite e lista de
    // pendentes comparam sempre normalizado.
    static String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    // "maria@exemplo.com" -> "m***@exemplo.com": a prévia confirma
    // para quem o convite foi sem entregar o e-mail inteiro a quem
    // só tem o link.
    static String maskEmail(String email) {
        int at = email.indexOf('@');
        if (at <= 0) {
            return "***";
        }
        return email.charAt(0) + "***" + email.substring(at);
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
