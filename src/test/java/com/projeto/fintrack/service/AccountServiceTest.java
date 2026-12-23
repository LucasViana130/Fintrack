package com.projeto.fintrack.service;

import com.projeto.fintrack.domain.entity.Account;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.enums.AccountRole;
import com.projeto.fintrack.domain.enums.AccountType;
import com.projeto.fintrack.domain.exception.BusinessException;
import com.projeto.fintrack.domain.exception.ForbiddenException;
import com.projeto.fintrack.domain.exception.ResourceNotFoundException;
import com.projeto.fintrack.dto.request.AccountRequest;
import com.projeto.fintrack.dto.response.AccountResponse;
import com.projeto.fintrack.mapper.AccountMapper;
import com.projeto.fintrack.repository.AccountRepository;
import com.projeto.fintrack.repository.AccountShareInviteRepository;
import com.projeto.fintrack.service.AccountAccessService.AccountAccess;
import com.projeto.fintrack.support.TestFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Testes unitários do {@link AccountService} (repositório e mapper mockados).
 *
 * <p>Regras centrais: nome único entre as contas <em>ativas</em> do mesmo
 * usuário, tipo imutável depois da criação (regra da Fase 1) e listagem
 * com saldos buscados numa consulta agrupada só — conta sem transações
 * aparece com saldo zero, não some da lista. A autorização em si
 * (dono/editor/leitor/terceiro) é do AccountAccessService e tem testes
 * próprios; aqui conferimos que cada operação pede o papel certo e
 * repassa papel e marca de compartilhada para a resposta.
 */
@ExtendWith(MockitoExtension.class)
class AccountServiceTest {

    @Mock
    private AccountRepository accountRepository;
    @Mock
    private AccountMapper accountMapper;
    @Mock
    private UserService userService;
    @Mock
    private AccountAccessService accountAccessService;
    @Mock
    private AccountShareInviteRepository inviteRepository;
    // Relógio fixo para o @InjectMocks entregar ao service.
    @Spy
    private Clock clock = Clock.fixed(
            Instant.parse("2026-12-23T15:00:00Z"), ZoneId.of("America/Sao_Paulo"));

    @InjectMocks
    private AccountService service;

    private User user;
    private Account account;

    @BeforeEach
    void setUp() {
        user = TestFixtures.user(1L);
        account = TestFixtures.account(10L, user);
        given(userService.getAuthenticatedUser()).willReturn(user);
    }

    // ---------- create ----------

    @Test
    @DisplayName("cria a conta ativa e devolve o saldo calculado")
    void create_validRequest_savesActiveAccountAndReturnsBalance() {
        AccountRequest request = TestFixtures.accountRequest();
        Account saved = TestFixtures.account(10L, user);
        AccountResponse expected = response(10L, "Conta Corrente", BigDecimal.ZERO);
        given(accountRepository.existsByNameAndUserIdAndActiveTrue("Conta Corrente", 1L))
                .willReturn(false);
        given(accountRepository.save(any(Account.class))).willReturn(saved);
        given(accountRepository.calculateBalance(10L)).willReturn(BigDecimal.ZERO);
        given(accountMapper.toResponseWithBalance(saved, BigDecimal.ZERO, AccountRole.OWNER, false))
                .willReturn(expected);

        AccountResponse result = service.create(request);

        assertThat(result).isEqualTo(expected);
        ArgumentCaptor<Account> captor = ArgumentCaptor.forClass(Account.class);
        verify(accountRepository).save(captor.capture());
        Account persisted = captor.getValue();
        assertThat(persisted.getUser()).isEqualTo(user);
        assertThat(persisted.getName()).isEqualTo("Conta Corrente");
        assertThat(persisted.getType()).isEqualTo(AccountType.CHECKING);
        assertThat(persisted.getDescription()).isEqualTo("Conta principal");
        assertThat(persisted.getActive()).isTrue();
    }

    @Test
    @DisplayName("rejeita nome duplicado entre contas ativas do mesmo usuário")
    void create_duplicateActiveName_throwsBusinessException() {
        given(accountRepository.existsByNameAndUserIdAndActiveTrue("Conta Corrente", 1L))
                .willReturn(true);

        assertThatThrownBy(() -> service.create(TestFixtures.accountRequest()))
                .isInstanceOf(BusinessException.class)
                .hasMessage("Você já possui uma conta ativa com este nome.");
        verify(accountRepository, never()).save(any());
    }

    // ---------- update ----------

    @Test
    @DisplayName("atualiza nome e descrição mantendo o tipo")
    void update_validRequest_updatesNameAndDescription() {
        AccountRequest request = new AccountRequest("Conta Salário", AccountType.CHECKING, "Nova descrição");
        AccountResponse expected = response(10L, "Conta Salário", new BigDecimal("500.00"));
        given(accountAccessService.requireOwner(10L, user))
                .willReturn(new AccountAccess(account, AccountRole.OWNER));
        given(accountRepository.existsByNameAndUserIdAndActiveTrue("Conta Salário", 1L))
                .willReturn(false);
        given(accountRepository.save(account)).willReturn(account);
        given(accountRepository.calculateBalance(10L)).willReturn(new BigDecimal("500.00"));
        given(accountMapper.toResponseWithBalance(
                        account, new BigDecimal("500.00"), AccountRole.OWNER, false))
                .willReturn(expected);

        AccountResponse result = service.update(10L, request);

        assertThat(result).isEqualTo(expected);
        assertThat(account.getName()).isEqualTo("Conta Salário");
        assertThat(account.getDescription()).isEqualTo("Nova descrição");
        assertThat(account.getType()).isEqualTo(AccountType.CHECKING);
    }

    @Test
    @DisplayName("rejeita atualização para nome já usado por outra conta ativa")
    void update_nameConflict_throwsBusinessException() {
        AccountRequest request = new AccountRequest("Poupança", AccountType.CHECKING, null);
        given(accountAccessService.requireOwner(10L, user))
                .willReturn(new AccountAccess(account, AccountRole.OWNER));
        given(accountRepository.existsByNameAndUserIdAndActiveTrue("Poupança", 1L))
                .willReturn(true);

        assertThatThrownBy(() -> service.update(10L, request))
                .isInstanceOf(BusinessException.class)
                .hasMessage("Você já possui uma conta ativa com este nome.");
        verify(accountRepository, never()).save(any());
    }

    @Test
    @DisplayName("mesmo nome em outra caixa não é conflito consigo mesma")
    void update_sameNameDifferentCase_doesNotCheckDuplication() {
        // A tela reenvia o nome atual ao editar a descrição; mudar só a
        // caixa das letras não pode disparar a checagem de duplicidade.
        AccountRequest request = new AccountRequest("CONTA CORRENTE", AccountType.CHECKING, "Outra descrição");
        given(accountAccessService.requireOwner(10L, user))
                .willReturn(new AccountAccess(account, AccountRole.OWNER));
        given(accountRepository.save(account)).willReturn(account);
        given(accountRepository.calculateBalance(10L)).willReturn(BigDecimal.ZERO);
        given(accountMapper.toResponseWithBalance(
                        account, BigDecimal.ZERO, AccountRole.OWNER, false))
                .willReturn(response(10L, "CONTA CORRENTE", BigDecimal.ZERO));

        service.update(10L, request);

        verify(accountRepository, never()).existsByNameAndUserIdAndActiveTrue(any(), any());
        assertThat(account.getName()).isEqualTo("CONTA CORRENTE");
    }

    @Test
    @DisplayName("rejeita alteração do tipo da conta após a criação")
    void update_differentType_throwsBusinessException() {
        AccountRequest request = new AccountRequest("Conta Corrente", AccountType.SAVINGS, null);
        given(accountAccessService.requireOwner(10L, user))
                .willReturn(new AccountAccess(account, AccountRole.OWNER));

        assertThatThrownBy(() -> service.update(10L, request))
                .isInstanceOf(BusinessException.class)
                .hasMessage("O tipo não pode ser alterado após a criação.");
        assertThat(account.getType()).isEqualTo(AccountType.CHECKING);
        verify(accountRepository, never()).save(any());
    }

    @Test
    @DisplayName("conta de terceiro resulta em não encontrada na atualização")
    void update_accountFromOutsider_throwsResourceNotFound() {
        given(accountAccessService.requireOwner(10L, user))
                .willThrow(new ResourceNotFoundException("Conta", 10L));

        assertThatThrownBy(() -> service.update(10L, TestFixtures.accountRequest()))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Conta com id 10 não encontrado.");
        verify(accountRepository, never()).save(any());
    }

    // ---------- findById, deactivate e listAll ----------

    @Test
    @DisplayName("busca a conta do usuário com o saldo")
    void findById_existing_returnsAccountWithBalance() {
        AccountResponse expected = response(10L, "Conta Corrente", new BigDecimal("-150.00"));
        given(accountAccessService.requireAccess(10L, user, AccountRole.VIEWER))
                .willReturn(new AccountAccess(account, AccountRole.OWNER));
        given(accountRepository.calculateBalance(10L)).willReturn(new BigDecimal("-150.00"));
        given(accountMapper.toResponseWithBalance(
                        account, new BigDecimal("-150.00"), AccountRole.OWNER, false))
                .willReturn(expected);

        assertThat(service.findById(10L)).isEqualTo(expected);
    }

    @Test
    @DisplayName("desativar marca a conta como inativa e salva")
    void deactivate_existing_setsActiveFalseAndSaves() {
        given(accountAccessService.requireOwner(10L, user))
                .willReturn(new AccountAccess(account, AccountRole.OWNER));

        service.deactivate(10L);

        assertThat(account.getActive()).isFalse();
        verify(accountRepository).save(account);
        // Desativar invalida os convites pendentes da conta.
        verify(inviteRepository).revokePendingForAccount(
                org.mockito.ArgumentMatchers.eq(10L), org.mockito.ArgumentMatchers.any());
    }

    @Test
    @DisplayName("desativar conta de terceiro resulta em não encontrada")
    void deactivate_accountFromOutsider_throwsResourceNotFound() {
        given(accountAccessService.requireOwner(10L, user))
                .willThrow(new ResourceNotFoundException("Conta", 10L));

        assertThatThrownBy(() -> service.deactivate(10L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Conta com id 10 não encontrado.");
        verify(accountRepository, never()).save(any());
    }

    @Test
    @DisplayName("lista contas usando a consulta agrupada e saldo zero para conta sem transações")
    void listAll_accountsWithAndWithoutTransactions_appliesGroupedBalancesAndZeroDefault() {
        Account withTransactions = TestFixtures.account(10L, user);
        Account withoutTransactions = TestFixtures.account(11L, user);
        withoutTransactions.setName("Poupança");
        given(accountAccessService.listAccessible(user)).willReturn(List.of(
                new AccountAccess(withTransactions, AccountRole.OWNER),
                new AccountAccess(withoutTransactions, AccountRole.OWNER)));
        given(accountAccessService.sharedAccountIds(List.of(10L, 11L)))
                .willReturn(Set.of());
        // A consulta agrupada só devolve linhas de contas com transações;
        // a conta 11 não aparece e deve entrar com saldo zero.
        given(accountRepository.calculateBalances(List.of(10L, 11L)))
                .willReturn(List.<Object[]>of(new Object[]{10L, new BigDecimal("-150.00")}));
        AccountResponse first = response(10L, "Conta Corrente", new BigDecimal("-150.00"));
        AccountResponse second = response(11L, "Poupança", BigDecimal.ZERO);
        given(accountMapper.toResponseWithBalance(
                        withTransactions, new BigDecimal("-150.00"), AccountRole.OWNER, false))
                .willReturn(first);
        given(accountMapper.toResponseWithBalance(
                        withoutTransactions, BigDecimal.ZERO, AccountRole.OWNER, false))
                .willReturn(second);

        List<AccountResponse> result = service.listAll();

        assertThat(result).containsExactly(first, second);
        // Uma consulta de contas + uma de saldos: nada de N+1.
        verify(accountRepository).calculateBalances(List.of(10L, 11L));
        verify(accountRepository, never()).calculateBalance(any());
    }

    @Test
    @DisplayName("usuário sem contas recebe lista vazia sem consultar saldos")
    void listAll_noAccounts_returnsEmptyWithoutBalanceQuery() {
        given(accountAccessService.listAccessible(user)).willReturn(List.of());

        assertThat(service.listAll()).isEmpty();
        verify(accountRepository, never()).calculateBalances(any());
    }

    // ---------- compartilhamento: leitura e ações do dono ----------

    @Test
    @DisplayName("leitor detalha a conta compartilhada com papel e marca de compartilhada")
    void findById_viewerOnSharedAccount_returnsViewerRoleAndSharedFlag() {
        User owner = TestFixtures.user(99L);
        Account shared = TestFixtures.account(10L, owner);
        AccountResponse expected = new AccountResponse(10L, "Conta Corrente",
                AccountType.CHECKING, "Conta principal", true, BigDecimal.ZERO, null,
                AccountRole.VIEWER, owner.getName(), true);
        given(accountAccessService.requireAccess(10L, user, AccountRole.VIEWER))
                .willReturn(new AccountAccess(shared, AccountRole.VIEWER));
        given(accountRepository.calculateBalance(10L)).willReturn(BigDecimal.ZERO);
        given(accountAccessService.isShared(10L)).willReturn(true);
        given(accountMapper.toResponseWithBalance(
                        shared, BigDecimal.ZERO, AccountRole.VIEWER, true))
                .willReturn(expected);

        AccountResponse result = service.findById(10L);

        assertThat(result.role()).isEqualTo(AccountRole.VIEWER);
        assertThat(result.ownerName()).isEqualTo(owner.getName());
        assertThat(result.shared()).isTrue();
    }

    @Test
    @DisplayName("terceiro detalhando conta alheia recebe não encontrada")
    void findById_outsider_throwsResourceNotFound() {
        given(accountAccessService.requireAccess(10L, user, AccountRole.VIEWER))
                .willThrow(new ResourceNotFoundException("Conta", 10L));

        assertThatThrownBy(() -> service.findById(10L))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(accountRepository, never()).calculateBalance(any());
    }

    @Test
    @DisplayName("editor tentando renomear recebe proibido e nada é salvo")
    void update_editor_throwsForbidden() {
        given(accountAccessService.requireOwner(10L, user))
                .willThrow(new ForbiddenException(
                        "Somente o dono da conta pode realizar esta ação."));

        assertThatThrownBy(() -> service.update(10L, TestFixtures.accountRequest()))
                .isInstanceOf(ForbiddenException.class);
        verify(accountRepository, never()).save(any());
    }

    @Test
    @DisplayName("leitor tentando desativar recebe proibido e nada é salvo")
    void deactivate_viewer_throwsForbidden() {
        given(accountAccessService.requireOwner(10L, user))
                .willThrow(new ForbiddenException(
                        "Somente o dono da conta pode realizar esta ação."));

        assertThatThrownBy(() -> service.deactivate(10L))
                .isInstanceOf(ForbiddenException.class);
        verify(accountRepository, never()).save(any());
    }

    @Test
    @DisplayName("listagem inclui a compartilhada com papel do convidado e marca shared")
    void listAll_withSharedAccount_includesItWithGuestRole() {
        Account own = TestFixtures.account(11L, user);
        User owner = TestFixtures.user(99L);
        Account shared = TestFixtures.account(10L, owner);
        given(accountAccessService.listAccessible(user)).willReturn(List.of(
                new AccountAccess(own, AccountRole.OWNER),
                new AccountAccess(shared, AccountRole.EDITOR)));
        given(accountRepository.calculateBalances(List.of(11L, 10L)))
                .willReturn(List.of());
        given(accountAccessService.sharedAccountIds(List.of(11L, 10L)))
                .willReturn(Set.of(10L));
        AccountResponse ownResponse = response(11L, "Conta Corrente", BigDecimal.ZERO);
        AccountResponse sharedResponse = new AccountResponse(10L, "Conta Corrente",
                AccountType.CHECKING, "Conta principal", true, BigDecimal.ZERO, null,
                AccountRole.EDITOR, owner.getName(), true);
        given(accountMapper.toResponseWithBalance(
                        own, BigDecimal.ZERO, AccountRole.OWNER, false))
                .willReturn(ownResponse);
        given(accountMapper.toResponseWithBalance(
                        shared, BigDecimal.ZERO, AccountRole.EDITOR, true))
                .willReturn(sharedResponse);

        List<AccountResponse> result = service.listAll();

        assertThat(result).containsExactly(ownResponse, sharedResponse);
        assertThat(result.get(1).role()).isEqualTo(AccountRole.EDITOR);
        assertThat(result.get(1).shared()).isTrue();
    }

    /** Resposta mínima só para conferir o que o service devolve. */
    private AccountResponse response(Long id, String name, BigDecimal balance) {
        return new AccountResponse(id, name, AccountType.CHECKING, "Conta principal",
                true, balance, null, AccountRole.OWNER, user.getName(), false);
    }
}
