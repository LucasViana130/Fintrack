package com.projeto.fintrack.service;

import com.projeto.fintrack.domain.entity.Account;
import com.projeto.fintrack.domain.entity.Category;
import com.projeto.fintrack.domain.entity.Transaction;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.enums.AccountRole;
import com.projeto.fintrack.domain.enums.TransactionType;
import com.projeto.fintrack.domain.exception.ForbiddenException;
import com.projeto.fintrack.domain.exception.BusinessException;
import com.projeto.fintrack.domain.exception.ResourceNotFoundException;
import com.projeto.fintrack.dto.request.InstallmentRequest;
import com.projeto.fintrack.dto.request.TransactionFilterRequest;
import com.projeto.fintrack.dto.request.TransactionRequest;
import com.projeto.fintrack.dto.response.TransactionResponse;
import com.projeto.fintrack.mapper.TransactionMapper;
import com.projeto.fintrack.repository.CategoryRepository;
import com.projeto.fintrack.repository.TransactionRepository;
import com.projeto.fintrack.support.TestFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Testes unitários do {@link TransactionService}: só a regra de negócio,
 * com repositórios e mapper substituídos por mocks (dublês). Nenhum
 * Spring, nenhum banco — por isso rodam em milissegundos no {@code mvn test}.
 *
 * <p>As regras centrais aqui são de autorização e consistência:
 * visibilidade e escrita são pela conta (dono e editor mexem, leitor
 * lê, terceiro recebe 404), a categoria é a do livro-caixa da conta
 * (padrão ou do dono dela), a conta precisa estar ativa e o tipo da
 * transação precisa combinar com o tipo da categoria. Em qualquer
 * falha, nada pode ser salvo.
 */
@ExtendWith(MockitoExtension.class)
class TransactionServiceTest {

    @Mock
    private TransactionRepository transactionRepository;
    @Mock
    private AccountAccessService accountAccessService;
    @Mock
    private CategoryRepository categoryRepository;
    @Mock
    private TransactionMapper transactionMapper;
    @Mock
    private UserService userService;
    // A listagem dispara a geração preguiçosa das recorrentes; aqui
    // ela é só um mock (o comportamento dela tem teste próprio).
    @Mock
    private RecurringTransactionService recurringTransactionService;

    // Alertas de orçamento têm teste próprio; aqui é só um dublê
    // para a checagem centralizada não interferir nestas regras.
    @Mock
    private BudgetAlertService budgetAlertService;

    // Métrica de negócio é só um dublê aqui.
    @Mock
    private com.projeto.fintrack.observability.BusinessMetrics businessMetrics;

    @InjectMocks
    private TransactionService service;

    private User user;
    private Account account;
    private Category category;

    @BeforeEach
    void setUp() {
        // Cenário base: usuário 1, conta 10 ativa e categoria 20 de despesa.
        user = TestFixtures.user(1L);
        account = TestFixtures.account(10L, user);
        category = TestFixtures.category(20L, user);
        given(userService.getAuthenticatedUser()).willReturn(user);
    }

    // Acesso de dono à conta dada, como o AccountAccessService
    // devolveria para a conta própria do usuário autenticado.
    private void givenOwnerAccess(Account ownedAccount) {
        given(accountAccessService.requireAccess(
                ownedAccount.getId(), user, AccountRole.EDITOR))
                .willReturn(new AccountAccessService.AccountAccess(ownedAccount, AccountRole.OWNER));
    }

    private void givenAccess(Account sharedAccount, AccountRole role, AccountRole minRole) {
        given(accountAccessService.requireAccess(sharedAccount.getId(), user, minRole))
                .willReturn(new AccountAccessService.AccountAccess(sharedAccount, role));
    }

    // ---------- create ----------

    @Test
    @DisplayName("cria a transação persistindo todos os campos da requisição")
    void create_validRequest_savesTransactionWithAllFields() {
        TransactionRequest request = TestFixtures.expenseRequest(10L, 20L);
        Transaction saved = TestFixtures.transaction(user, account, category);
        saved.setId(99L);
        TransactionResponse expected = response(99L);
        givenOwnerAccess(account);
        given(categoryRepository.findAvailableByIdForUser(20L, 1L)).willReturn(Optional.of(category));
        given(transactionRepository.save(any(Transaction.class))).willReturn(saved);
        given(transactionMapper.toResponse(saved, AccountRole.OWNER)).willReturn(expected);

        TransactionResponse result = service.create(request);

        assertThat(result).isEqualTo(expected);
        // Captura a entidade que foi para o save e confere campo a campo:
        // é ela que o JPA gravaria no banco.
        ArgumentCaptor<Transaction> captor = ArgumentCaptor.forClass(Transaction.class);
        verify(transactionRepository).save(captor.capture());
        Transaction persisted = captor.getValue();
        assertThat(persisted.getCreatedBy()).isEqualTo(user);
        assertThat(persisted.getAccount()).isEqualTo(account);
        assertThat(persisted.getCategory()).isEqualTo(category);
        assertThat(persisted.getType()).isEqualTo(TransactionType.EXPENSE);
        assertThat(persisted.getAmount()).isEqualByComparingTo("150.00");
        assertThat(persisted.getDescription()).isEqualTo("Mercado");
        assertThat(persisted.getDate()).isEqualTo(TestFixtures.DEFAULT_DATE);
        assertThat(persisted.getId()).isNull();
        // Despesa manual passa pela checagem centralizada de alertas.
        verify(budgetAlertService).checkAfterExpenseChange(eq(user), anyCollection());
    }

    @Test
    @DisplayName("rejeita transação em conta inexistente ou de outro usuário")
    void create_accountNotFoundOrFromAnotherUser_throwsResourceNotFound() {
        // Conta de outro usuário e conta inexistente são indistinguíveis
        // de propósito: a busca já filtra pelo dono e devolve vazio.
        given(accountAccessService.requireAccess(10L, user, AccountRole.EDITOR))
                .willThrow(new ResourceNotFoundException("Conta", 10L));

        assertThatThrownBy(() -> service.create(TestFixtures.expenseRequest(10L, 20L)))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Conta com id 10 não encontrado.");
        verify(transactionRepository, never()).save(any());
    }

    @Test
    @DisplayName("rejeita transação em conta inativa")
    void create_inactiveAccount_throwsBusinessException() {
        account.setActive(false);
        givenOwnerAccess(account);

        assertThatThrownBy(() -> service.create(TestFixtures.expenseRequest(10L, 20L)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("inativa");
        verify(transactionRepository, never()).save(any());
    }

    @Test
    @DisplayName("rejeita transação em categoria indisponível (inexistente, inativa ou de outro usuário)")
    void create_categoryUnavailable_throwsResourceNotFound() {
        // Quem decide a disponibilidade é a consulta do repositório
        // (ativa e própria ou padrão); vazio aqui vira "não encontrado".
        givenOwnerAccess(account);
        given(categoryRepository.findAvailableByIdForUser(20L, 1L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.create(TestFixtures.expenseRequest(10L, 20L)))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Categoria com id 20 não encontrado.");
        verify(transactionRepository, never()).save(any());
    }

    @Test
    @DisplayName("rejeita transação cujo tipo difere do tipo da categoria")
    void create_typeDifferentFromCategory_throwsBusinessException() {
        category.setType(TransactionType.INCOME);
        givenOwnerAccess(account);
        given(categoryRepository.findAvailableByIdForUser(20L, 1L)).willReturn(Optional.of(category));

        assertThatThrownBy(() -> service.create(TestFixtures.expenseRequest(10L, 20L)))
                .isInstanceOf(BusinessException.class)
                .hasMessage("O tipo da transação (EXPENSE) não é compatível com o tipo da categoria (INCOME).");
        verify(transactionRepository, never()).save(any());
    }

    // ---------- update ----------

    @Test
    @DisplayName("atualiza todos os campos da transação existente")
    void update_validRequest_updatesAllFields() {
        Transaction existing = TestFixtures.transaction(user, account, category);
        existing.setId(99L);
        Account newAccount = TestFixtures.account(11L, user);
        Category incomeCategory = TestFixtures.category(21L, user);
        incomeCategory.setType(TransactionType.INCOME);
        // No update o tipo PODE mudar, desde que combine com a categoria.
        TransactionRequest request = new TransactionRequest(11L, 21L, TransactionType.INCOME,
                new BigDecimal("3000.00"), "Salário", LocalDate.of(2026, 3, 5));
        TransactionResponse expected = response(99L);
        given(transactionRepository.findByIdWithDetails(99L)).willReturn(Optional.of(existing));
        givenOwnerAccess(account);
        givenOwnerAccess(newAccount);
        given(categoryRepository.findAvailableByIdForUser(21L, 1L)).willReturn(Optional.of(incomeCategory));
        given(transactionRepository.save(existing)).willReturn(existing);
        given(transactionMapper.toResponse(existing, AccountRole.OWNER)).willReturn(expected);

        TransactionResponse result = service.update(99L, request);

        assertThat(result).isEqualTo(expected);
        assertThat(existing.getAccount()).isEqualTo(newAccount);
        assertThat(existing.getCategory()).isEqualTo(incomeCategory);
        assertThat(existing.getType()).isEqualTo(TransactionType.INCOME);
        assertThat(existing.getAmount()).isEqualByComparingTo("3000.00");
        assertThat(existing.getDescription()).isEqualTo("Salário");
        assertThat(existing.getDate()).isEqualTo(LocalDate.of(2026, 3, 5));
        assertThat(existing.getCreatedBy()).isEqualTo(user);
    }

    @Test
    @DisplayName("rejeita atualização de transação inexistente ou de outro usuário")
    void update_transactionNotFound_throwsResourceNotFound() {
        given(transactionRepository.findByIdWithDetails(99L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.update(99L, TestFixtures.expenseRequest(10L, 20L)))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Transação com id 99 não encontrado.");
        verify(transactionRepository, never()).save(any());
    }

    @Test
    @DisplayName("rejeita atualização para conta inativa sem alterar a transação")
    void update_inactiveAccount_throwsBusinessExceptionAndKeepsEntityUntouched() {
        Transaction existing = TestFixtures.transaction(user, account, category);
        existing.setId(99L);
        Account inactive = TestFixtures.account(11L, user);
        inactive.setActive(false);
        given(transactionRepository.findByIdWithDetails(99L)).willReturn(Optional.of(existing));
        givenOwnerAccess(account);
        givenOwnerAccess(inactive);

        assertThatThrownBy(() -> service.update(99L, TestFixtures.expenseRequest(11L, 20L)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("inativa");
        // A validação acontece antes dos setters: nada muda na entidade.
        assertThat(existing.getAccount()).isEqualTo(account);
        verify(transactionRepository, never()).save(any());
    }

    @Test
    @DisplayName("rejeita atualização com tipo incompatível com a categoria")
    void update_typeIncompatibleWithCategory_throwsBusinessException() {
        Transaction existing = TestFixtures.transaction(user, account, category);
        existing.setId(99L);
        category.setType(TransactionType.INCOME);
        given(transactionRepository.findByIdWithDetails(99L)).willReturn(Optional.of(existing));
        givenOwnerAccess(account);
        given(categoryRepository.findAvailableByIdForUser(20L, 1L)).willReturn(Optional.of(category));

        assertThatThrownBy(() -> service.update(99L, TestFixtures.expenseRequest(10L, 20L)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("não é compatível");
        verify(transactionRepository, never()).save(any());
    }

    // ---------- findById e delete ----------

    @Test
    @DisplayName("busca a transação do próprio usuário pelo id")
    void findById_existing_returnsResponse() {
        Transaction existing = TestFixtures.transaction(user, account, category);
        existing.setId(99L);
        TransactionResponse expected = response(99L);
        given(transactionRepository.findByIdWithDetails(99L)).willReturn(Optional.of(existing));
        givenAccess(account, AccountRole.OWNER, AccountRole.VIEWER);
        given(transactionMapper.toResponse(existing, AccountRole.OWNER)).willReturn(expected);

        assertThat(service.findById(99L)).isEqualTo(expected);
    }

    @Test
    @DisplayName("transação inexistente ou de outro usuário resulta em não encontrado")
    void findById_notFound_throwsResourceNotFound() {
        given(transactionRepository.findByIdWithDetails(99L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.findById(99L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Transação com id 99 não encontrado.");
    }

    @Test
    @DisplayName("exclui a transação do próprio usuário")
    void delete_existing_deletesTransaction() {
        Transaction existing = TestFixtures.transaction(user, account, category);
        existing.setId(99L);
        given(transactionRepository.findByIdWithDetails(99L)).willReturn(Optional.of(existing));
        givenOwnerAccess(account);

        service.delete(99L);

        verify(transactionRepository).delete(existing);
    }

    @Test
    @DisplayName("excluir transação inexistente ou de outro usuário resulta em não encontrado")
    void delete_notFound_throwsResourceNotFound() {
        given(transactionRepository.findByIdWithDetails(99L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.delete(99L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Transação com id 99 não encontrado.");
        verify(transactionRepository, never()).delete(any(Transaction.class));
    }

    // ---------- listWithFilters ----------

    @Test
    @DisplayName("sem page e size usa página 0, tamanho 10 e ordenação por data decrescente")
    void listWithFilters_withoutPageAndSize_usesDefaultsAndDateDescSort() {
        TransactionFilterRequest filter =
                new TransactionFilterRequest(null, null, null, null, null, null, null);
        Transaction existing = TestFixtures.transaction(user, account, category);
        Page<Transaction> page = new PageImpl<>(List.of(existing));
        given(accountAccessService.listAccessible(user)).willReturn(List.of(
                new AccountAccessService.AccountAccess(account, AccountRole.OWNER)));
        given(transactionRepository.findAll(any(Specification.class), any(Pageable.class)))
                .willReturn(page);
        given(transactionMapper.toResponse(existing, AccountRole.OWNER)).willReturn(response(99L));

        var result = service.listWithFilters(filter);

        // O envelope próprio carrega o conteúdo e os metadados que o
        // frontend lê (content e totalPages), sem expor o PageImpl.
        assertThat(result.content()).hasSize(1);
        assertThat(result.page()).isZero();
        assertThat(result.number()).isZero();
        assertThat(result.totalElements()).isEqualTo(1);
        assertThat(result.totalPages()).isEqualTo(1);
        assertThat(result.first()).isTrue();
        assertThat(result.last()).isTrue();
        // Captura a paginação enviada ao repositório para provar os padrões
        // e a ordenação estável (data, criação e id, tudo decrescente).
        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        verify(transactionRepository).findAll(any(Specification.class), captor.capture());
        Pageable pageable = captor.getValue();
        assertThat(pageable.getPageNumber()).isZero();
        assertThat(pageable.getPageSize()).isEqualTo(10);
        assertThat(pageable.getSort()).containsExactly(
                Sort.Order.desc("date"), Sort.Order.desc("createdAt"), Sort.Order.desc("id"));
    }

    @Test
    @DisplayName("respeita page e size informados no filtro")
    void listWithFilters_withPageAndSize_usesGivenValues() {
        TransactionFilterRequest filter =
                new TransactionFilterRequest(null, null, TransactionType.EXPENSE, 20L, 10L, 2, 5);
        given(accountAccessService.listAccessible(user)).willReturn(List.of());
        given(transactionRepository.findAll(any(Specification.class), any(Pageable.class)))
                .willReturn(new PageImpl<>(List.of()));

        service.listWithFilters(filter);

        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        verify(transactionRepository).findAll(any(Specification.class), captor.capture());
        assertThat(captor.getValue().getPageNumber()).isEqualTo(2);
        assertThat(captor.getValue().getPageSize()).isEqualTo(5);
    }

    // ---------- parcelamento ----------

    @Test
    @DisplayName("cria as parcelas dividindo o total em centavos, com resto nas primeiras")
    void createInstallments_totalWithRemainder_splitsInCentsAndSumsExactly() {
        // R$ 100 em 3 não divide exato: 33,34 + 33,33 + 33,33.
        InstallmentRequest request = new InstallmentRequest(10L, 20L, TransactionType.EXPENSE,
                new BigDecimal("100.00"), 3, "Notebook", LocalDate.of(2026, 3, 10));
        givenOwnerAccess(account);
        given(categoryRepository.findAvailableByIdForUser(20L, 1L)).willReturn(Optional.of(category));
        given(transactionRepository.saveAll(any())).willAnswer(inv -> inv.getArgument(0));
        given(transactionMapper.toResponse(any(Transaction.class), eq(AccountRole.OWNER))).willReturn(response(99L));

        List<TransactionResponse> result = service.createInstallments(request);

        assertThat(result).hasSize(3);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Transaction>> captor = ArgumentCaptor.forClass(List.class);
        verify(transactionRepository).saveAll(captor.capture());
        List<Transaction> saved = captor.getValue();
        assertThat(saved).extracting(Transaction::getAmount)
                .containsExactly(new BigDecimal("33.34"), new BigDecimal("33.33"), new BigDecimal("33.33"));
        // A soma das parcelas fecha exatamente com o total da compra.
        assertThat(saved.stream().map(Transaction::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add))
                .isEqualByComparingTo("100.00");
        // Todas no mesmo grupo (UUID), numeradas de 1 a 3, descrição com sufixo.
        assertThat(saved).extracting(Transaction::getInstallmentGroupId)
                .containsOnly(saved.get(0).getInstallmentGroupId());
        assertThat(UUID.fromString(saved.get(0).getInstallmentGroupId())).isNotNull();
        assertThat(saved).extracting(Transaction::getInstallmentNumber).containsExactly(1, 2, 3);
        assertThat(saved).extracting(Transaction::getInstallmentTotal).containsOnly(3);
        assertThat(saved).extracting(Transaction::getDescription)
                .containsExactly("Notebook (1/3)", "Notebook (2/3)", "Notebook (3/3)");
        assertThat(saved).extracting(Transaction::getDate).containsExactly(
                LocalDate.of(2026, 3, 10), LocalDate.of(2026, 4, 10), LocalDate.of(2026, 5, 10));
        // Parcelamento inteiro, uma checagem só com todos os meses.
        verify(budgetAlertService).checkAfterExpenseChange(eq(user), anyCollection());
    }

    @Test
    @DisplayName("ajusta o fim do mês sem deriva: 31/01 gera 28/02 e depois 31/03")
    void createInstallments_firstDateOnMonthEnd_adjustsWithoutDrift() {
        InstallmentRequest request = new InstallmentRequest(10L, 20L, TransactionType.EXPENSE,
                new BigDecimal("300.00"), 3, null, LocalDate.of(2026, 1, 31));
        givenOwnerAccess(account);
        given(categoryRepository.findAvailableByIdForUser(20L, 1L)).willReturn(Optional.of(category));
        given(transactionRepository.saveAll(any())).willAnswer(inv -> inv.getArgument(0));
        given(transactionMapper.toResponse(any(Transaction.class), eq(AccountRole.OWNER))).willReturn(response(99L));

        service.createInstallments(request);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Transaction>> captor = ArgumentCaptor.forClass(List.class);
        verify(transactionRepository).saveAll(captor.capture());
        List<Transaction> saved = captor.getValue();
        // Fevereiro/2026 tem 28 dias; março volta para o dia 31 porque
        // cada data sai da inicial, não da parcela anterior.
        assertThat(saved).extracting(Transaction::getDate).containsExactly(
                LocalDate.of(2026, 1, 31), LocalDate.of(2026, 2, 28), LocalDate.of(2026, 3, 31));
        // Sem descrição informada, sobra só o sufixo da parcela.
        assertThat(saved).extracting(Transaction::getDescription)
                .containsExactly("(1/3)", "(2/3)", "(3/3)");
    }

    @Test
    @DisplayName("rejeita parcelamento com tipo divergente do tipo da categoria")
    void createInstallments_typeDifferentFromCategory_throwsBusinessException() {
        category.setType(TransactionType.INCOME);
        givenOwnerAccess(account);
        given(categoryRepository.findAvailableByIdForUser(20L, 1L)).willReturn(Optional.of(category));

        assertThatThrownBy(() -> service.createInstallments(TestFixtures.installmentRequest(10L, 20L)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("não é compatível");
        verify(transactionRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("rejeita parcelamento em conta de outro usuário")
    void createInstallments_accountFromAnotherUser_throwsResourceNotFound() {
        given(accountAccessService.requireAccess(10L, user, AccountRole.EDITOR))
                .willThrow(new ResourceNotFoundException("Conta", 10L));

        assertThatThrownBy(() -> service.createInstallments(TestFixtures.installmentRequest(10L, 20L)))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Conta com id 10 não encontrado.");
        verify(transactionRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("exclui todas as parcelas do grupo do próprio usuário")
    void deleteInstallmentGroup_existingGroup_deletesAllInstallments() {
        String groupId = UUID.randomUUID().toString();
        List<Transaction> group = List.of(
                TestFixtures.transaction(user, account, category),
                TestFixtures.transaction(user, account, category));
        given(transactionRepository
                .findByInstallmentGroupIdOrderByInstallmentNumberAsc(groupId))
                .willReturn(group);
        givenOwnerAccess(account);

        service.deleteInstallmentGroup(groupId);

        verify(transactionRepository).deleteAll(group);
    }

    @Test
    @DisplayName("excluir grupo inexistente ou de outro usuário resulta em não encontrado")
    void deleteInstallmentGroup_notFoundOrFromAnotherUser_throwsResourceNotFound() {
        String groupId = UUID.randomUUID().toString();
        // A busca já filtra pelo dono: grupo alheio volta vazio, igual
        // a grupo que nunca existiu.
        given(transactionRepository
                .findByInstallmentGroupIdOrderByInstallmentNumberAsc(groupId))
                .willReturn(List.of());

        assertThatThrownBy(() -> service.deleteInstallmentGroup(groupId))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Parcelamento com id " + groupId + " não encontrado.");
        verify(transactionRepository, never()).deleteAll(any());
    }


    // ---------- conta compartilhada: matriz dono/editor/leitor/terceiro ----------
    //
    // Cenário: a conta 10 é da dona (usuária 2) e está compartilhada
    // com o usuário autenticado (1) no papel de cada teste. A
    // categoria 20 é da dona — é ela que vale no livro-caixa da conta.

    private User owner() {
        User owner = TestFixtures.user(2L);
        owner.setName("Dona da Conta");
        return owner;
    }

    private Account sharedAccount(User owner) {
        return TestFixtures.account(10L, owner);
    }

    @Test
    @DisplayName("editor lança na conta compartilhada com categoria da dona, autoria dele")
    void create_editorOnSharedAccount_savesWithEditorAsAuthor() {
        User owner = owner();
        Account shared = sharedAccount(owner);
        Category ownerCategory = TestFixtures.category(20L, owner);
        Transaction saved = TestFixtures.transaction(user, shared, ownerCategory);
        saved.setId(99L);
        givenAccess(shared, AccountRole.EDITOR, AccountRole.EDITOR);
        // A busca da categoria é pelo dono da conta (2), não por quem lança (1).
        given(categoryRepository.findAvailableByIdForUser(20L, 2L))
                .willReturn(Optional.of(ownerCategory));
        given(transactionRepository.save(any(Transaction.class))).willReturn(saved);
        given(transactionMapper.toResponse(saved, AccountRole.EDITOR)).willReturn(response(99L));

        service.create(TestFixtures.expenseRequest(10L, 20L));

        ArgumentCaptor<Transaction> captor = ArgumentCaptor.forClass(Transaction.class);
        verify(transactionRepository).save(captor.capture());
        assertThat(captor.getValue().getCreatedBy()).isEqualTo(user);
        assertThat(captor.getValue().getAccount()).isEqualTo(shared);
        assertThat(captor.getValue().getCategory()).isEqualTo(ownerCategory);
    }

    @Test
    @DisplayName("editor não lança com categoria própria na conta compartilhada")
    void create_editorWithOwnCategoryOnSharedAccount_throwsResourceNotFound() {
        User owner = owner();
        Account shared = sharedAccount(owner);
        givenAccess(shared, AccountRole.EDITOR, AccountRole.EDITOR);
        // Categoria 30 é do editor: no livro-caixa da conta ela não
        // existe, e a resposta é o mesmo 404 de categoria inexistente.
        given(categoryRepository.findAvailableByIdForUser(30L, 2L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.create(TestFixtures.expenseRequest(10L, 30L)))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Categoria com id 30 não encontrado.");
        verify(transactionRepository, never()).save(any());
    }

    @Test
    @DisplayName("leitor não cria transação na conta compartilhada (403)")
    void create_viewerOnSharedAccount_throwsForbidden() {
        given(accountAccessService.requireAccess(10L, user, AccountRole.EDITOR))
                .willThrow(new ForbiddenException("Você não tem permissão para realizar esta ação nesta conta."));

        assertThatThrownBy(() -> service.create(TestFixtures.expenseRequest(10L, 20L)))
                .isInstanceOf(ForbiddenException.class);
        verify(transactionRepository, never()).save(any());
    }

    @Test
    @DisplayName("leitor lê a transação da conta compartilhada, com papel de leitor")
    void findById_viewerOnSharedAccount_returnsResponse() {
        User owner = owner();
        Account shared = sharedAccount(owner);
        Transaction existing = TestFixtures.transaction(owner, shared, TestFixtures.category(20L, owner));
        existing.setId(99L);
        given(transactionRepository.findByIdWithDetails(99L)).willReturn(Optional.of(existing));
        givenAccess(shared, AccountRole.VIEWER, AccountRole.VIEWER);
        given(transactionMapper.toResponse(existing, AccountRole.VIEWER)).willReturn(response(99L));

        assertThat(service.findById(99L)).isEqualTo(response(99L));
    }

    @Test
    @DisplayName("terceiro recebe 404 da transação, sem vazar a conta por trás")
    void findById_outsider_throwsTransactionNotFound() {
        User owner = owner();
        Account shared = sharedAccount(owner);
        Transaction existing = TestFixtures.transaction(owner, shared, TestFixtures.category(20L, owner));
        existing.setId(99L);
        given(transactionRepository.findByIdWithDetails(99L)).willReturn(Optional.of(existing));
        given(accountAccessService.requireAccess(10L, user, AccountRole.VIEWER))
                .willThrow(new ResourceNotFoundException("Conta", 10L));

        assertThatThrownBy(() -> service.findById(99L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Transação com id 99 não encontrado.");
    }

    @Test
    @DisplayName("editor edita lançamento da dona na conta compartilhada")
    void update_editorOnSharedAccount_updatesOwnerTransaction() {
        User owner = owner();
        Account shared = sharedAccount(owner);
        Category ownerCategory = TestFixtures.category(20L, owner);
        Transaction existing = TestFixtures.transaction(owner, shared, ownerCategory);
        existing.setId(99L);
        given(transactionRepository.findByIdWithDetails(99L)).willReturn(Optional.of(existing));
        givenAccess(shared, AccountRole.EDITOR, AccountRole.EDITOR);
        given(categoryRepository.findAvailableByIdForUser(20L, 2L))
                .willReturn(Optional.of(ownerCategory));
        given(transactionRepository.save(existing)).willReturn(existing);
        given(transactionMapper.toResponse(existing, AccountRole.EDITOR)).willReturn(response(99L));

        service.update(99L, TestFixtures.expenseRequest(10L, 20L));

        // A autoria continua sendo de quem lançou originalmente.
        assertThat(existing.getCreatedBy()).isEqualTo(owner);
        verify(transactionRepository).save(existing);
    }

    @Test
    @DisplayName("leitor não edita nem exclui lançamento da conta compartilhada (403)")
    void updateAndDelete_viewerOnSharedAccount_throwsForbidden() {
        User owner = owner();
        Account shared = sharedAccount(owner);
        Transaction existing = TestFixtures.transaction(owner, shared, TestFixtures.category(20L, owner));
        existing.setId(99L);
        given(transactionRepository.findByIdWithDetails(99L)).willReturn(Optional.of(existing));
        given(accountAccessService.requireAccess(10L, user, AccountRole.EDITOR))
                .willThrow(new ForbiddenException("Você não tem permissão para realizar esta ação nesta conta."));

        assertThatThrownBy(() -> service.update(99L, TestFixtures.expenseRequest(10L, 20L)))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.delete(99L))
                .isInstanceOf(ForbiddenException.class);
        verify(transactionRepository, never()).save(any());
        verify(transactionRepository, never()).delete(any(Transaction.class));
    }

    @Test
    @DisplayName("mover lançamento para conta onde é só leitor é recusado (403)")
    void update_moveToViewerAccount_throwsForbidden() {
        // Origem: conta própria do usuário. Destino: conta 11 da dona,
        // onde ele é apenas leitor — mover para lá esconderia o
        // lançamento de quem deveria ver.
        Transaction existing = TestFixtures.transaction(user, account, category);
        existing.setId(99L);
        given(transactionRepository.findByIdWithDetails(99L)).willReturn(Optional.of(existing));
        givenOwnerAccess(account);
        given(accountAccessService.requireAccess(11L, user, AccountRole.EDITOR))
                .willThrow(new ForbiddenException("Você não tem permissão para realizar esta ação nesta conta."));

        assertThatThrownBy(() -> service.update(99L, TestFixtures.expenseRequest(11L, 20L)))
                .isInstanceOf(ForbiddenException.class);
        assertThat(existing.getAccount()).isEqualTo(account);
        verify(transactionRepository, never()).save(any());
    }

    @Test
    @DisplayName("mover lançamento para conta de terceiro responde 404")
    void update_moveToOutsiderAccount_throwsResourceNotFound() {
        Transaction existing = TestFixtures.transaction(user, account, category);
        existing.setId(99L);
        given(transactionRepository.findByIdWithDetails(99L)).willReturn(Optional.of(existing));
        givenOwnerAccess(account);
        given(accountAccessService.requireAccess(11L, user, AccountRole.EDITOR))
                .willThrow(new ResourceNotFoundException("Conta", 11L));

        assertThatThrownBy(() -> service.update(99L, TestFixtures.expenseRequest(11L, 20L)))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Conta com id 11 não encontrado.");
        verify(transactionRepository, never()).save(any());
    }

    @Test
    @DisplayName("editor exclui o parcelamento da conta compartilhada")
    void deleteInstallmentGroup_editorOnSharedAccount_deletesAll() {
        User owner = owner();
        Account shared = sharedAccount(owner);
        String groupId = UUID.randomUUID().toString();
        List<Transaction> group = List.of(
                TestFixtures.transaction(owner, shared, TestFixtures.category(20L, owner)),
                TestFixtures.transaction(user, shared, TestFixtures.category(20L, owner)));
        given(transactionRepository
                .findByInstallmentGroupIdOrderByInstallmentNumberAsc(groupId))
                .willReturn(group);
        givenAccess(shared, AccountRole.EDITOR, AccountRole.EDITOR);

        service.deleteInstallmentGroup(groupId);

        verify(transactionRepository).deleteAll(group);
    }

    @Test
    @DisplayName("leitor não exclui parcelamento (403) e terceiro recebe 404")
    void deleteInstallmentGroup_viewerForbidden_outsiderNotFound() {
        User owner = owner();
        Account shared = sharedAccount(owner);
        String groupId = UUID.randomUUID().toString();
        List<Transaction> group = List.of(
                TestFixtures.transaction(owner, shared, TestFixtures.category(20L, owner)));
        given(transactionRepository
                .findByInstallmentGroupIdOrderByInstallmentNumberAsc(groupId))
                .willReturn(group);
        given(accountAccessService.requireAccess(10L, user, AccountRole.EDITOR))
                .willThrow(new ForbiddenException("Você não tem permissão para realizar esta ação nesta conta."))
                .willThrow(new ResourceNotFoundException("Conta", 10L));

        assertThatThrownBy(() -> service.deleteInstallmentGroup(groupId))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> service.deleteInstallmentGroup(groupId))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Parcelamento com id " + groupId + " não encontrado.");
        verify(transactionRepository, never()).deleteAll(any());
    }

    @Test
    @DisplayName("parcelamento na conta compartilhada exige editor e usa categoria da dona")
    void createInstallments_editorOnSharedAccount_savesInstallments() {
        User owner = owner();
        Account shared = sharedAccount(owner);
        Category ownerCategory = TestFixtures.category(20L, owner);
        givenAccess(shared, AccountRole.EDITOR, AccountRole.EDITOR);
        given(categoryRepository.findAvailableByIdForUser(20L, 2L))
                .willReturn(Optional.of(ownerCategory));
        given(transactionRepository.saveAll(any())).willAnswer(inv -> inv.getArgument(0));
        given(transactionMapper.toResponse(any(Transaction.class), eq(AccountRole.EDITOR)))
                .willReturn(response(99L));

        List<TransactionResponse> result =
                service.createInstallments(TestFixtures.installmentRequest(10L, 20L));

        assertThat(result).hasSize(3);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Transaction>> captor = ArgumentCaptor.forClass(List.class);
        verify(transactionRepository).saveAll(captor.capture());
        assertThat(captor.getValue()).allSatisfy(installment -> {
            assertThat(installment.getCreatedBy()).isEqualTo(user);
            assertThat(installment.getAccount()).isEqualTo(shared);
            assertThat(installment.getCategory()).isEqualTo(ownerCategory);
        });
    }

    /** Resposta mínima só para conferir que o service devolve o que o mapper produz. */
    private TransactionResponse response(Long id) {
        return new TransactionResponse(id, TransactionType.EXPENSE, new BigDecimal("150.00"),
                "Mercado", TestFixtures.DEFAULT_DATE, null, null, null, null, null, null, "Usuária de Teste", AccountRole.OWNER);
    }
}
