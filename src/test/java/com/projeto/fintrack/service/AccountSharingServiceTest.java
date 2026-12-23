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
import com.projeto.fintrack.dto.response.InviteCreatedResponse;
import com.projeto.fintrack.repository.AccountShareInviteRepository;
import com.projeto.fintrack.repository.AccountShareRepository;
import com.projeto.fintrack.repository.UserRepository;
import com.projeto.fintrack.service.AccountAccessService.AccountAccess;
import com.projeto.fintrack.support.TestFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Testes do convite e do ciclo de vida do compartilhamento: quem pode
 * convidar/revogar/sair (dono/editor/leitor/terceiro), token só como
 * hash, validade, uso único, e-mail normalizado, tetos antiabuso e a
 * limpeza da revogação (regras recorrentes do ex-convidado param).
 *
 * <p>Os repositórios são mocks com comportamento de verdade sobre
 * listas em memória, como no teste da recuperação de senha: dá para
 * exercitar o fluxo inteiro (convidar → link do e-mail → aceitar)
 * sem banco e sem e-mail de verdade.
 */
@ExtendWith(MockitoExtension.class)
class AccountSharingServiceTest {

    private static final class MutableClock extends Clock {
        private Instant now = LocalDateTime.of(2026, 12, 23, 12, 0)
                .atZone(ZoneId.of("America/Sao_Paulo")).toInstant();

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
    private AccountAccessService accountAccessService;
    @Mock
    private AccountShareRepository shareRepository;
    @Mock
    private AccountShareInviteRepository inviteRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private UserService userService;
    @Mock
    private RecurringTransactionService recurringTransactionService;
    @Mock
    private BrevoEmailSender emailSender;
    @Mock
    private PlatformTransactionManager transactionManager;

    private final MutableClock clock = new MutableClock();
    private final List<AccountShare> shares = new ArrayList<>();
    private final List<AccountShareInvite> invites = new ArrayList<>();
    private final AtomicLong ids = new AtomicLong(100);

    private AccountSharingService service;
    private User owner;
    private User guest;
    private Account account;

    @BeforeEach
    void setUp() {
        service = new AccountSharingService(
                accountAccessService, shareRepository, inviteRepository,
                userRepository, userService, recurringTransactionService,
                emailSender, clock, transactionManager,
                7, 10, 10, "https://fintrack-web-rosy.vercel.app");

        owner = TestFixtures.user(1L);
        owner.setName("Dono");
        owner.setEmail("dono@teste.example.com");
        guest = TestFixtures.user(2L);
        guest.setName("Maria");
        guest.setEmail("maria@teste.example.com");
        account = TestFixtures.account(10L, owner);
        account.setName("Conta Conjunta");

        lenient().when(userService.getAuthenticatedUser()).thenReturn(owner);
        lenient().when(accountAccessService.requireOwner(10L, owner))
                .thenReturn(new AccountAccess(account, AccountRole.OWNER));

        // Repositórios em memória: salvar e buscar mexem nas listas
        // como o banco faria, incluindo ids gerados.
        lenient().when(shareRepository.save(any(AccountShare.class))).thenAnswer(inv -> {
            AccountShare share = inv.getArgument(0);
            if (share.getId() == null) {
                share.setId(ids.incrementAndGet());
            }
            if (!shares.contains(share)) {
                shares.add(share);
            }
            return share;
        });
        lenient().when(inviteRepository.save(any(AccountShareInvite.class)))
                .thenAnswer(inv -> storeInvite(inv.getArgument(0)));
        lenient().when(inviteRepository.saveAndFlush(any(AccountShareInvite.class)))
                .thenAnswer(inv -> storeInvite(inv.getArgument(0)));
        lenient().when(shareRepository.findByAccountIdAndUserId(anyLong(), anyLong()))
                .thenAnswer(inv -> shares.stream()
                        .filter(s -> s.getAccount().getId().equals(inv.getArgument(0))
                                && s.getUser().getId().equals(inv.getArgument(1)))
                        .findFirst());
        lenient().when(inviteRepository.findByTokenHashForPreview(anyString()))
                .thenAnswer(inv -> invites.stream()
                        .filter(i -> i.getTokenHash().equals(inv.getArgument(0)))
                        .findFirst());
        lenient().when(inviteRepository.findByTokenHash(anyString()))
                .thenAnswer(inv -> invites.stream()
                        .filter(i -> i.getTokenHash().equals(inv.getArgument(0)))
                        .findFirst());
        lenient().when(inviteRepository.findById(anyLong()))
                .thenAnswer(inv -> invites.stream()
                        .filter(i -> i.getId().equals(inv.getArgument(0)))
                        .findFirst());
        lenient().when(inviteRepository.findByIdForUpdate(anyLong()))
                .thenAnswer(inv -> invites.stream()
                        .filter(i -> i.getId().equals(inv.getArgument(0)))
                        .findFirst());
        lenient().when(inviteRepository
                        .findByAccountIdAndInvitedEmailAndAcceptedAtIsNullAndRevokedAtIsNull(
                                anyLong(), anyString()))
                .thenAnswer(inv -> invites.stream()
                        .filter(i -> i.getAccount().getId().equals(inv.getArgument(0))
                                && i.getInvitedEmail().equals(inv.getArgument(1))
                                && i.getAcceptedAt() == null && i.getRevokedAt() == null)
                        .findFirst());
        lenient().when(userRepository.findByEmailIgnoreCase(anyString()))
                .thenReturn(Optional.empty());
        lenient().when(emailSender.sendAccountShareInvite(
                        anyString(), anyString(), anyString(), anyString(),
                        anyString(), eq(false)))
                .thenReturn(true);
        lenient().when(emailSender.sendAccountShareInvite(
                        anyString(), anyString(), anyString(), anyString(),
                        anyString(), eq(true)))
                .thenReturn(true);
    }

    private AccountShareInvite storeInvite(AccountShareInvite invite) {
        if (invite.getId() == null) {
            invite.setId(ids.incrementAndGet());
        }
        if (!invites.contains(invite)) {
            invites.add(invite);
        }
        return invite;
    }

    /** Convite pendente já gravado, com token conhecido do teste. */
    private AccountShareInvite storedInvite(String email, ShareRole role, String token) {
        AccountShareInvite invite = AccountShareInvite.builder()
                .account(account)
                .invitedEmail(email)
                .role(role)
                .tokenHash(RefreshTokenService.hash(token))
                .expiresAt(LocalDateTime.now(clock).plusDays(7))
                .invitedBy(owner)
                .createdAt(LocalDateTime.now(clock))
                .build();
        return storeInvite(invite);
    }

    private AccountShare storedShare(User user, ShareRole role) {
        AccountShare share = AccountShare.builder()
                .account(account).user(user).role(role)
                .createdAt(LocalDateTime.now(clock))
                .updatedAt(LocalDateTime.now(clock))
                .build();
        share.setId(ids.incrementAndGet());
        shares.add(share);
        return share;
    }

    // ---------- convidar ----------

    @Test
    @DisplayName("convida normalizando o e-mail, guarda só o hash e manda o link")
    void invite_valid_normalizesEmailStoresHashAndSendsLink() {
        InviteCreatedResponse response = service.invite(10L,
                new ShareInviteRequest("  Maria@Teste.Example.COM ", ShareRole.EDITOR));

        assertThat(response.email()).isEqualTo("maria@teste.example.com");
        assertThat(response.role()).isEqualTo(ShareRole.EDITOR);
        assertThat(response.emailSent()).isTrue();
        assertThat(response.expiresAt())
                .isEqualTo(LocalDateTime.of(2026, 12, 30, 12, 0));

        assertThat(invites).hasSize(1);
        AccountShareInvite saved = invites.get(0);
        assertThat(saved.getTokenHash()).hasSize(64);

        ArgumentCaptor<String> link = ArgumentCaptor.forClass(String.class);
        verify(emailSender).sendAccountShareInvite(
                eq("maria@teste.example.com"), eq("Dono"), eq("Conta Conjunta"),
                eq("edição"), link.capture(), eq(false));
        String token = link.getValue().substring(link.getValue().indexOf("token=") + 6);
        // O banco guarda o hash do token do link, nunca o token.
        assertThat(RefreshTokenService.hash(token)).isEqualTo(saved.getTokenHash());
        assertThat(link.getValue()).startsWith(
                "https://fintrack-web-rosy.vercel.app/accept-invite?token=");
    }

    @Test
    @DisplayName("sem e-mail enviado, a resposta avisa com emailSent=false")
    void invite_emailFails_reportsEmailSentFalse() {
        when(emailSender.sendAccountShareInvite(
                anyString(), anyString(), anyString(), anyString(), anyString(), eq(false)))
                .thenReturn(false);

        InviteCreatedResponse response = service.invite(10L,
                new ShareInviteRequest("maria@teste.example.com", ShareRole.VIEWER));

        assertThat(response.emailSent()).isFalse();
        // O convite continua criado: dá para reenviar depois.
        assertThat(invites).hasSize(1);
    }

    @Test
    @DisplayName("e-mail com formato inválido é recusado depois da normalização")
    void invite_invalidEmail_rejected() {
        assertThatThrownBy(() -> service.invite(10L,
                new ShareInviteRequest(" nao-e-email ", ShareRole.VIEWER)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("inválido");
        assertThat(invites).isEmpty();
    }

    @Test
    @DisplayName("convidar o próprio e-mail é recusado, sem distinguir caixa")
    void invite_ownEmail_rejected() {
        assertThatThrownBy(() -> service.invite(10L,
                new ShareInviteRequest("DONO@teste.example.com", ShareRole.VIEWER)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("dono");
        assertThat(invites).isEmpty();
    }

    @Test
    @DisplayName("convidar quem já tem acesso é recusado")
    void invite_alreadyMember_rejected() {
        storedShare(guest, ShareRole.VIEWER);
        when(userRepository.findByEmailIgnoreCase("maria@teste.example.com"))
                .thenReturn(Optional.of(guest));

        assertThatThrownBy(() -> service.invite(10L,
                new ShareInviteRequest("maria@teste.example.com", ShareRole.EDITOR)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("já tem acesso");
    }

    @Test
    @DisplayName("convite pendente duplicado é recusado")
    void invite_duplicatePending_rejected() {
        storedInvite("maria@teste.example.com", ShareRole.VIEWER, "token-antigo");

        assertThatThrownBy(() -> service.invite(10L,
                new ShareInviteRequest("maria@teste.example.com", ShareRole.EDITOR)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("pendente");
        assertThat(invites).hasSize(1);
    }

    @Test
    @DisplayName("convite vencido é encerrado e um novo pode ser criado")
    void invite_expiredPending_replaced() {
        AccountShareInvite expired = storedInvite(
                "maria@teste.example.com", ShareRole.VIEWER, "token-vencido");
        expired.setExpiresAt(LocalDateTime.now(clock).minusDays(1));

        service.invite(10L,
                new ShareInviteRequest("maria@teste.example.com", ShareRole.EDITOR));

        assertThat(expired.getRevokedAt()).isNotNull();
        assertThat(invites).hasSize(2);
    }

    @Test
    @DisplayName("teto de pessoas por conta barra o convite")
    void invite_peopleCap_rejected() {
        when(shareRepository.countByAccountId(10L)).thenReturn(10L);

        assertThatThrownBy(() -> service.invite(10L,
                new ShareInviteRequest("maria@teste.example.com", ShareRole.VIEWER)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("limite de 10 pessoas");
    }

    @Test
    @DisplayName("teto diário de convites do dono barra o convite")
    void invite_dailyCap_rejected() {
        when(inviteRepository.countByInvitedByIdAndCreatedAtAfter(eq(1L), any()))
                .thenReturn(10L);

        assertThatThrownBy(() -> service.invite(10L,
                new ShareInviteRequest("maria@teste.example.com", ShareRole.VIEWER)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Limite de convites por dia");
    }

    @Test
    @DisplayName("editor não convida (403) e terceiro não enxerga a conta (404)")
    void invite_editorForbidden_thirdNotFound() {
        User editor = TestFixtures.user(3L);
        when(userService.getAuthenticatedUser()).thenReturn(editor);
        when(accountAccessService.requireOwner(10L, editor))
                .thenThrow(new ForbiddenException("Somente o dono da conta pode realizar esta ação."));
        assertThatThrownBy(() -> service.invite(10L,
                new ShareInviteRequest("maria@teste.example.com", ShareRole.VIEWER)))
                .isInstanceOf(ForbiddenException.class);

        User third = TestFixtures.user(4L);
        when(userService.getAuthenticatedUser()).thenReturn(third);
        when(accountAccessService.requireOwner(10L, third))
                .thenThrow(new ResourceNotFoundException("Conta", 10L));
        assertThatThrownBy(() -> service.invite(10L,
                new ShareInviteRequest("maria@teste.example.com", ShareRole.VIEWER)))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("conta desativada não pode ser compartilhada")
    void invite_inactiveAccount_rejected() {
        account.setActive(false);

        assertThatThrownBy(() -> service.invite(10L,
                new ShareInviteRequest("maria@teste.example.com", ShareRole.VIEWER)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("desativada");
    }

    // ---------- listar, papel, revogar, sair ----------

    @Test
    @DisplayName("lista membros e convites pendentes válidos, sem os vencidos")
    void listSharing_membersAndValidInvites() {
        storedShare(guest, ShareRole.EDITOR);
        storedInvite("joao@teste.example.com", ShareRole.VIEWER, "token-joao");
        AccountShareInvite expired = storedInvite(
                "ana@teste.example.com", ShareRole.VIEWER, "token-ana");
        expired.setExpiresAt(LocalDateTime.now(clock).minusHours(1));
        when(shareRepository.findByAccountIdWithUser(10L)).thenReturn(shares);
        when(inviteRepository
                .findByAccountIdAndAcceptedAtIsNullAndRevokedAtIsNullOrderByCreatedAtAsc(10L))
                .thenReturn(invites);

        var response = service.listSharing(10L);

        assertThat(response.members()).hasSize(1);
        assertThat(response.members().get(0).email()).isEqualTo("maria@teste.example.com");
        assertThat(response.invites()).hasSize(1);
        assertThat(response.invites().get(0).email()).isEqualTo("joao@teste.example.com");
    }

    @Test
    @DisplayName("dono troca o papel de leitor para editor sem novo convite")
    void changeRole_updatesShare() {
        storedShare(guest, ShareRole.VIEWER);

        var response = service.changeRole(10L, 2L, new ShareRoleRequest(ShareRole.EDITOR));

        assertThat(response.role()).isEqualTo(ShareRole.EDITOR);
        assertThat(shares.get(0).getRole()).isEqualTo(ShareRole.EDITOR);
    }

    @Test
    @DisplayName("revogar apaga o acesso, desativa regras do convidado e mata convites dele")
    void revoke_cleansUp() {
        AccountShare share = storedShare(guest, ShareRole.EDITOR);

        service.revoke(10L, 2L);

        verify(shareRepository).delete(share);
        verify(recurringTransactionService).deactivateRulesCreatedByGuest(10L, 2L);
        verify(inviteRepository).revokePendingForAccountAndEmail(
                eq(10L), eq("maria@teste.example.com"), any());
    }

    @Test
    @DisplayName("revogar quem não tem acesso é 404")
    void revoke_notMember_notFound() {
        assertThatThrownBy(() -> service.revoke(10L, 99L))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("convidado sai do compartilhamento com a mesma limpeza")
    void leave_guest_cleansUp() {
        AccountShare share = storedShare(guest, ShareRole.VIEWER);
        when(userService.getAuthenticatedUser()).thenReturn(guest);
        when(accountAccessService.requireAccess(10L, guest, AccountRole.VIEWER))
                .thenReturn(new AccountAccess(account, AccountRole.VIEWER));

        service.leave(10L);

        verify(shareRepository).delete(share);
        verify(recurringTransactionService).deactivateRulesCreatedByGuest(10L, 2L);
    }

    @Test
    @DisplayName("dono não sai da própria conta e terceiro recebe 404")
    void leave_ownerForbidden_thirdNotFound() {
        when(accountAccessService.requireAccess(10L, owner, AccountRole.VIEWER))
                .thenReturn(new AccountAccess(account, AccountRole.OWNER));
        assertThatThrownBy(() -> service.leave(10L))
                .isInstanceOf(ForbiddenException.class);

        User third = TestFixtures.user(4L);
        when(userService.getAuthenticatedUser()).thenReturn(third);
        when(accountAccessService.requireAccess(10L, third, AccountRole.VIEWER))
                .thenThrow(new ResourceNotFoundException("Conta", 10L));
        assertThatThrownBy(() -> service.leave(10L))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    // ---------- reenviar e cancelar ----------

    @Test
    @DisplayName("reenviar invalida o link anterior e gera token novo")
    void resend_invalidatesPrevious() {
        AccountShareInvite pending = storedInvite(
                "maria@teste.example.com", ShareRole.VIEWER, "token-antigo");

        InviteCreatedResponse response = service.resendInvite(10L, pending.getId());

        assertThat(pending.getRevokedAt()).isNotNull();
        assertThat(invites).hasSize(2);
        assertThat(response.inviteId()).isNotEqualTo(pending.getId());
        // O link antigo não abre mais nem a prévia.
        assertThatThrownBy(() -> service.preview("token-antigo"))
                .isInstanceOf(BusinessException.class)
                .hasMessage(AccountSharingService.INVALID_INVITE_MESSAGE);
    }

    @Test
    @DisplayName("reenviar ou cancelar convite de outra conta é 404")
    void resendCancel_otherAccount_notFound() {
        Account other = TestFixtures.account(11L, owner);
        AccountShareInvite invite = storedInvite(
                "maria@teste.example.com", ShareRole.VIEWER, "token-outra");
        invite.setAccount(other);

        assertThatThrownBy(() -> service.resendInvite(10L, invite.getId()))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.cancelInvite(10L, invite.getId()))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("cancelar mata o link do convite")
    void cancel_killsLink() {
        AccountShareInvite pending = storedInvite(
                "maria@teste.example.com", ShareRole.VIEWER, "token-cancelado");

        service.cancelInvite(10L, pending.getId());

        assertThat(pending.getRevokedAt()).isNotNull();
        assertThatThrownBy(() -> service.preview("token-cancelado"))
                .isInstanceOf(BusinessException.class)
                .hasMessage(AccountSharingService.INVALID_INVITE_MESSAGE);
    }

    // ---------- prévia e aceite pelo link ----------

    @Test
    @DisplayName("prévia mostra conta, quem convidou, papel e e-mail mascarado")
    void preview_showsMaskedEmail() {
        storedInvite("maria@teste.example.com", ShareRole.EDITOR, "token-valido");

        var preview = service.preview("token-valido");

        assertThat(preview.accountName()).isEqualTo("Conta Conjunta");
        assertThat(preview.inviterName()).isEqualTo("Dono");
        assertThat(preview.role()).isEqualTo(ShareRole.EDITOR);
        assertThat(preview.invitedEmailMasked()).isEqualTo("m***@teste.example.com");
    }

    @Test
    @DisplayName("token desconhecido, expirado, usado e revogado: mesmo erro genérico")
    void preview_invalidStates_sameGenericError() {
        assertThatThrownBy(() -> service.preview("token-que-nao-existe"))
                .isInstanceOf(BusinessException.class)
                .hasMessage(AccountSharingService.INVALID_INVITE_MESSAGE);

        AccountShareInvite expired = storedInvite(
                "maria@teste.example.com", ShareRole.VIEWER, "token-expirado");
        expired.setExpiresAt(LocalDateTime.now(clock).minusMinutes(1));
        assertThatThrownBy(() -> service.preview("token-expirado"))
                .hasMessage(AccountSharingService.INVALID_INVITE_MESSAGE);

        AccountShareInvite used = storedInvite(
                "maria@teste.example.com", ShareRole.VIEWER, "token-usado");
        used.setAcceptedAt(LocalDateTime.now(clock));
        assertThatThrownBy(() -> service.preview("token-usado"))
                .hasMessage(AccountSharingService.INVALID_INVITE_MESSAGE);

        AccountShareInvite revoked = storedInvite(
                "maria@teste.example.com", ShareRole.VIEWER, "token-revogado");
        revoked.setRevokedAt(LocalDateTime.now(clock));
        assertThatThrownBy(() -> service.preview("token-revogado"))
                .hasMessage(AccountSharingService.INVALID_INVITE_MESSAGE);
    }

    @Test
    @DisplayName("aceitar pelo link cria o acesso e consome o convite")
    void acceptByToken_createsShareAndConsumesInvite() {
        AccountShareInvite invite = storedInvite(
                "maria@teste.example.com", ShareRole.EDITOR, "token-aceite");
        when(userService.getAuthenticatedUser()).thenReturn(guest);

        var response = service.acceptByToken("token-aceite");

        assertThat(response.accountId()).isEqualTo(10L);
        assertThat(response.role()).isEqualTo(ShareRole.EDITOR);
        assertThat(shares).hasSize(1);
        assertThat(shares.get(0).getUser()).isEqualTo(guest);
        assertThat(invite.getAcceptedAt()).isNotNull();
        // Uso único: o mesmo link não aceita de novo.
        assertThatThrownBy(() -> service.acceptByToken("token-aceite"))
                .hasMessage(AccountSharingService.INVALID_INVITE_MESSAGE);
    }

    @Test
    @DisplayName("aceitar logado com outro e-mail é 403 explicando")
    void acceptByToken_wrongEmail_forbidden() {
        storedInvite("maria@teste.example.com", ShareRole.VIEWER, "token-maria");
        User other = TestFixtures.user(5L);
        other.setEmail("outra@teste.example.com");
        when(userService.getAuthenticatedUser()).thenReturn(other);

        assertThatThrownBy(() -> service.acceptByToken("token-maria"))
                .isInstanceOf(ForbiddenException.class)
                .hasMessageContaining("outro e-mail");
        assertThat(shares).isEmpty();
    }

    @Test
    @DisplayName("aceitar com e-mail em outra caixa funciona (comparação normalizada)")
    void acceptByToken_emailCaseInsensitive() {
        storedInvite("maria@teste.example.com", ShareRole.VIEWER, "token-caixa");
        guest.setEmail("Maria@Teste.Example.com");
        when(userService.getAuthenticatedUser()).thenReturn(guest);

        service.acceptByToken("token-caixa");

        assertThat(shares).hasSize(1);
    }

    @Test
    @DisplayName("quem já tem acesso não aceita de novo")
    void acceptByToken_alreadyMember_rejected() {
        storedShare(guest, ShareRole.VIEWER);
        storedInvite("maria@teste.example.com", ShareRole.EDITOR, "token-repetido");
        when(userService.getAuthenticatedUser()).thenReturn(guest);

        assertThatThrownBy(() -> service.acceptByToken("token-repetido"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("já tem acesso");
    }

    // ---------- pendentes dentro do app ----------

    @Test
    @DisplayName("lista, aceita e recusa convites pendentes do próprio e-mail")
    void pending_listAcceptDecline() {
        AccountShareInvite invite = storedInvite(
                "maria@teste.example.com", ShareRole.VIEWER, "token-pendente");
        when(userService.getAuthenticatedUser()).thenReturn(guest);
        when(inviteRepository.findPendingForEmail(
                eq("maria@teste.example.com"), any()))
                .thenReturn(List.of(invite));

        var pending = service.listPendingForMe();
        assertThat(pending).hasSize(1);
        assertThat(pending.get(0).accountName()).isEqualTo("Conta Conjunta");
        assertThat(pending.get(0).inviterName()).isEqualTo("Dono");

        service.acceptPending(invite.getId());
        assertThat(shares).hasSize(1);
        assertThat(invite.getAcceptedAt()).isNotNull();

        AccountShareInvite second = storedInvite(
                "maria@teste.example.com", ShareRole.EDITOR, "token-recusado");
        service.declinePending(second.getId());
        assertThat(second.getRevokedAt()).isNotNull();
    }

    @Test
    @DisplayName("convite pendente de outra pessoa é 404 ao aceitar ou recusar")
    void pending_otherPerson_notFound() {
        AccountShareInvite invite = storedInvite(
                "maria@teste.example.com", ShareRole.VIEWER, "token-da-maria");
        User other = TestFixtures.user(5L);
        other.setEmail("outra@teste.example.com");
        when(userService.getAuthenticatedUser()).thenReturn(other);

        assertThatThrownBy(() -> service.acceptPending(invite.getId()))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> service.declinePending(invite.getId()))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(shareRepository, never()).save(any());
    }

    @Test
    @DisplayName("convite vencido não aceita nem pelo link nem pela lista")
    void accept_expired_genericError() {
        AccountShareInvite invite = storedInvite(
                "maria@teste.example.com", ShareRole.VIEWER, "token-velho");
        when(userService.getAuthenticatedUser()).thenReturn(guest);
        clock.advance(Duration.ofDays(8));

        assertThatThrownBy(() -> service.acceptByToken("token-velho"))
                .hasMessage(AccountSharingService.INVALID_INVITE_MESSAGE);
        assertThatThrownBy(() -> service.acceptPending(invite.getId()))
                .hasMessage(AccountSharingService.INVALID_INVITE_MESSAGE);
    }
}
