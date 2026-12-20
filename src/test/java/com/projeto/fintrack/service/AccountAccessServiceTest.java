package com.projeto.fintrack.service;

import com.projeto.fintrack.domain.entity.Account;
import com.projeto.fintrack.domain.entity.AccountShare;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.enums.AccountRole;
import com.projeto.fintrack.domain.enums.ShareRole;
import com.projeto.fintrack.domain.exception.ForbiddenException;
import com.projeto.fintrack.domain.exception.ResourceNotFoundException;
import com.projeto.fintrack.repository.AccountRepository;
import com.projeto.fintrack.repository.AccountShareRepository;
import com.projeto.fintrack.service.AccountAccessService.AccountAccess;
import com.projeto.fintrack.support.TestFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Testes unitários do {@link AccountAccessService} (repositórios mockados).
 *
 * <p>É a matriz de autorização do compartilhamento num lugar só:
 * dono pode tudo, editor lê e lança mas não manda na conta, leitor só
 * lê, e terceiro recebe o mesmo 404 de conta inexistente — a
 * existência da conta nunca vaza para quem não tem acesso. Papel
 * insuficiente de quem já tem acesso é 403, não 404.
 */
@ExtendWith(MockitoExtension.class)
class AccountAccessServiceTest {

    @Mock
    private AccountRepository accountRepository;
    @Mock
    private AccountShareRepository accountShareRepository;

    @InjectMocks
    private AccountAccessService service;

    private User owner;
    private User editor;
    private User viewer;
    private User outsider;
    private Account account;

    @BeforeEach
    void setUp() {
        owner = TestFixtures.user(1L);
        editor = TestFixtures.user(2L);
        viewer = TestFixtures.user(3L);
        outsider = TestFixtures.user(4L);
        account = TestFixtures.account(10L, owner);
    }

    private void accountExists() {
        given(accountRepository.findByIdWithOwner(10L)).willReturn(Optional.of(account));
    }

    private void shareExists(User guest, ShareRole role) {
        AccountShare share = TestFixtures.accountShare(account, guest, role);
        given(accountShareRepository.findByAccountIdAndUserId(10L, guest.getId()))
                .willReturn(Optional.of(share));
    }

    // ---------- requireAccess: quem lê ----------

    @Test
    @DisplayName("dono lê a própria conta com papel OWNER, sem consultar compartilhamentos")
    void requireAccess_ownerReading_returnsOwnerRole() {
        accountExists();

        AccountAccess access = service.requireAccess(10L, owner, AccountRole.VIEWER);

        assertThat(access.account()).isEqualTo(account);
        assertThat(access.role()).isEqualTo(AccountRole.OWNER);
        verify(accountShareRepository, never()).findByAccountIdAndUserId(10L, 1L);
    }

    @Test
    @DisplayName("editor lê a conta compartilhada com papel EDITOR")
    void requireAccess_editorReading_returnsEditorRole() {
        accountExists();
        shareExists(editor, ShareRole.EDITOR);

        AccountAccess access = service.requireAccess(10L, editor, AccountRole.VIEWER);

        assertThat(access.role()).isEqualTo(AccountRole.EDITOR);
    }

    @Test
    @DisplayName("leitor lê a conta compartilhada com papel VIEWER")
    void requireAccess_viewerReading_returnsViewerRole() {
        accountExists();
        shareExists(viewer, ShareRole.VIEWER);

        AccountAccess access = service.requireAccess(10L, viewer, AccountRole.VIEWER);

        assertThat(access.role()).isEqualTo(AccountRole.VIEWER);
    }

    @Test
    @DisplayName("terceiro sem acesso recebe não encontrado, sem vazar que a conta existe")
    void requireAccess_outsiderReading_throwsResourceNotFound() {
        accountExists();
        given(accountShareRepository.findByAccountIdAndUserId(10L, 4L))
                .willReturn(Optional.empty());

        assertThatThrownBy(() -> service.requireAccess(10L, outsider, AccountRole.VIEWER))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Conta com id 10 não encontrado.");
    }

    @Test
    @DisplayName("conta inexistente recebe o mesmo não encontrado do terceiro")
    void requireAccess_missingAccount_throwsResourceNotFound() {
        given(accountRepository.findByIdWithOwner(10L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.requireAccess(10L, owner, AccountRole.VIEWER))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Conta com id 10 não encontrado.");
    }

    // ---------- requireAccess: papel mínimo de escrita ----------

    @Test
    @DisplayName("editor atende ao papel mínimo de escrita")
    void requireAccess_editorWriting_returnsEditorRole() {
        accountExists();
        shareExists(editor, ShareRole.EDITOR);

        AccountAccess access = service.requireAccess(10L, editor, AccountRole.EDITOR);

        assertThat(access.role()).isEqualTo(AccountRole.EDITOR);
    }

    @Test
    @DisplayName("dono atende a qualquer papel mínimo, inclusive o de editor")
    void requireAccess_ownerWriting_returnsOwnerRole() {
        accountExists();

        AccountAccess access = service.requireAccess(10L, owner, AccountRole.EDITOR);

        assertThat(access.role()).isEqualTo(AccountRole.OWNER);
    }

    @Test
    @DisplayName("leitor tentando escrever recebe proibido, não não encontrado")
    void requireAccess_viewerWriting_throwsForbidden() {
        accountExists();
        shareExists(viewer, ShareRole.VIEWER);

        assertThatThrownBy(() -> service.requireAccess(10L, viewer, AccountRole.EDITOR))
                .isInstanceOf(ForbiddenException.class)
                .hasMessage("Você não tem permissão para realizar esta ação nesta conta.");
    }

    // ---------- requireOwner ----------

    @Test
    @DisplayName("dono passa na exigência de dono")
    void requireOwner_owner_returnsOwnerRole() {
        accountExists();

        assertThat(service.requireOwner(10L, owner).role()).isEqualTo(AccountRole.OWNER);
    }

    @Test
    @DisplayName("editor em ação só do dono recebe proibido")
    void requireOwner_editor_throwsForbidden() {
        accountExists();
        shareExists(editor, ShareRole.EDITOR);

        assertThatThrownBy(() -> service.requireOwner(10L, editor))
                .isInstanceOf(ForbiddenException.class)
                .hasMessage("Somente o dono da conta pode realizar esta ação.");
    }

    @Test
    @DisplayName("leitor em ação só do dono recebe proibido")
    void requireOwner_viewer_throwsForbidden() {
        accountExists();
        shareExists(viewer, ShareRole.VIEWER);

        assertThatThrownBy(() -> service.requireOwner(10L, viewer))
                .isInstanceOf(ForbiddenException.class)
                .hasMessage("Somente o dono da conta pode realizar esta ação.");
    }

    @Test
    @DisplayName("terceiro em ação só do dono recebe não encontrado")
    void requireOwner_outsider_throwsResourceNotFound() {
        accountExists();
        given(accountShareRepository.findByAccountIdAndUserId(10L, 4L))
                .willReturn(Optional.empty());

        assertThatThrownBy(() -> service.requireOwner(10L, outsider))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    // ---------- conta desativada ----------

    @Test
    @DisplayName("conta desativada some para o convidado, mesmo com acesso vigente")
    void requireAccess_guestOnInactiveAccount_throwsResourceNotFound() {
        account.setActive(false);
        accountExists();

        assertThatThrownBy(() -> service.requireAccess(10L, editor, AccountRole.VIEWER))
                .isInstanceOf(ResourceNotFoundException.class);
        // Nem chega a consultar o compartilhamento: para o convidado,
        // a conta simplesmente não existe mais.
        verify(accountShareRepository, never()).findByAccountIdAndUserId(10L, 2L);
    }

    @Test
    @DisplayName("dono continua enxergando a própria conta desativada")
    void requireAccess_ownerOnInactiveAccount_returnsOwnerRole() {
        account.setActive(false);
        accountExists();

        assertThat(service.requireAccess(10L, owner, AccountRole.VIEWER).role())
                .isEqualTo(AccountRole.OWNER);
    }

    // ---------- listagem e visibilidade ----------

    @Test
    @DisplayName("lista próprias primeiro e compartilhadas depois, cada uma com seu papel")
    void listAccessible_ownAndShared_returnsOwnFirstWithRoles() {
        Account own = TestFixtures.account(11L, editor);
        AccountShare share = TestFixtures.accountShare(account, editor, ShareRole.EDITOR);
        given(accountRepository.findByUserIdAndActiveTrue(2L)).willReturn(List.of(own));
        given(accountShareRepository.findActiveSharedWithUser(2L)).willReturn(List.of(share));

        List<AccountAccess> result = service.listAccessible(editor);

        assertThat(result).hasSize(2);
        assertThat(result.get(0).account()).isEqualTo(own);
        assertThat(result.get(0).role()).isEqualTo(AccountRole.OWNER);
        assertThat(result.get(1).account()).isEqualTo(account);
        assertThat(result.get(1).role()).isEqualTo(AccountRole.EDITOR);
    }

    @Test
    @DisplayName("ids acessíveis vêm da consulta de visibilidade do repositório")
    void accessibleAccountIds_user_returnsRepositoryIds() {
        given(accountRepository.findAccessibleAccountIds(2L)).willReturn(List.of(10L, 11L));

        assertThat(service.accessibleAccountIds(editor)).containsExactly(10L, 11L);
    }

    @Test
    @DisplayName("isShared reflete a existência de convidado na conta")
    void isShared_accountWithGuest_returnsTrue() {
        given(accountShareRepository.existsByAccountId(10L)).willReturn(true);

        assertThat(service.isShared(10L)).isTrue();
    }

    @Test
    @DisplayName("sharedAccountIds devolve só as contas com convidado, sem repetir")
    void sharedAccountIds_mixedAccounts_returnsSharedOnes() {
        given(accountShareRepository.findSharedAccountIds(List.of(10L, 11L, 12L)))
                .willReturn(List.of(10L, 12L));

        assertThat(service.sharedAccountIds(List.of(10L, 11L, 12L)))
                .containsExactlyInAnyOrder(10L, 12L);
    }

    @Test
    @DisplayName("sharedAccountIds sem contas não consulta o banco")
    void sharedAccountIds_empty_returnsEmptyWithoutQuery() {
        assertThat(service.sharedAccountIds(List.of())).isEmpty();
        verify(accountShareRepository, never()).findSharedAccountIds(List.of());
    }

    // ---------- roleIn / rolesByAccountId (fatia 4) ----------

    @Test
    @DisplayName("roleIn devolve o papel sem lançar: dono, convidado e terceiro (nulo)")
    void roleIn_ownerGuestAndOutsider() {
        shareExists(editor, ShareRole.EDITOR);
        given(accountShareRepository.findByAccountIdAndUserId(10L, 4L))
                .willReturn(Optional.empty());

        assertThat(service.roleIn(account, owner)).isEqualTo(AccountRole.OWNER);
        assertThat(service.roleIn(account, editor)).isEqualTo(AccountRole.EDITOR);
        // Nulo é o sinal de "sem acesso" para quem decide entre 404,
        // 403 e mascarar o lado da transferência.
        assertThat(service.roleIn(account, outsider)).isNull();
    }

    @Test
    @DisplayName("roleIn em conta desativada: convidado perde o papel, dono mantém")
    void roleIn_inactiveAccount_guestLosesRoleOwnerKeeps() {
        account.setActive(false);

        assertThat(service.roleIn(account, editor)).isNull();
        assertThat(service.roleIn(account, owner)).isEqualTo(AccountRole.OWNER);
        verify(accountShareRepository, never()).findByAccountIdAndUserId(10L, 2L);
    }

    @Test
    @DisplayName("rolesByAccountId monta o mapa papel por conta das listagens")
    void rolesByAccountId_ownAndShared_returnsMap() {
        Account own = TestFixtures.account(11L, editor);
        AccountShare share = TestFixtures.accountShare(account, editor, ShareRole.VIEWER);
        given(accountRepository.findByUserIdAndActiveTrue(2L)).willReturn(List.of(own));
        given(accountShareRepository.findActiveSharedWithUser(2L)).willReturn(List.of(share));

        assertThat(service.rolesByAccountId(editor))
                .containsEntry(11L, AccountRole.OWNER)
                .containsEntry(10L, AccountRole.VIEWER)
                .hasSize(2);
    }
}
