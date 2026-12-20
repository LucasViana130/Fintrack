package com.projeto.fintrack.service;

import com.projeto.fintrack.domain.entity.Account;
import com.projeto.fintrack.domain.entity.Category;
import com.projeto.fintrack.domain.entity.RecurringTransaction;
import com.projeto.fintrack.domain.entity.Transaction;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.enums.AccountRole;
import com.projeto.fintrack.domain.enums.TransactionType;
import com.projeto.fintrack.domain.exception.BusinessException;
import com.projeto.fintrack.domain.exception.ForbiddenException;
import com.projeto.fintrack.domain.exception.ResourceNotFoundException;
import com.projeto.fintrack.dto.request.RecurringTransactionRequest;
import com.projeto.fintrack.dto.response.RecurringTransactionResponse;
import com.projeto.fintrack.repository.CategoryRepository;
import com.projeto.fintrack.repository.RecurringTransactionRepository;
import com.projeto.fintrack.repository.TransactionRepository;
import com.projeto.fintrack.support.TestFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * Testes unitários do {@link RecurringTransactionService}.
 *
 * <p>Relógio fixo em 15/03/2026: "hoje" é sempre 15 de março, então
 * uma recorrente do dia 10 já venceu neste mês e uma do dia 20 ainda
 * não. É isso que permite testar a geração preguiçosa sem depender
 * do dia em que o teste roda.
 *
 * <p>Com o compartilhamento, a matriz é pela conta da regra: leitor
 * vê, editor cria/edita/pausa/exclui e reponta só com editor nos dois
 * lados, terceiro recebe 404. E a geração preguiçosa é por acesso à
 * conta — a visita do editor ou do leitor materializa a ocorrência
 * da regra da dona, com autoria da dona.
 */
@ExtendWith(MockitoExtension.class)
class RecurringTransactionServiceTest {

    @Mock
    private RecurringTransactionRepository recurringRepository;
    @Mock
    private TransactionRepository transactionRepository;
    @Mock
    private AccountAccessService accountAccessService;
    @Mock
    private CategoryRepository categoryRepository;
    @Mock
    private UserService userService;
    @Mock
    private BudgetAlertService budgetAlertService;

    private RecurringTransactionService service;
    private User user;
    private User editor;
    private User viewer;
    private User outsider;
    private Account account;
    private Category expenseCategory;

    @BeforeEach
    void setUp() {
        Clock fixedClock = Clock.fixed(
                Instant.parse("2026-03-15T12:00:00Z"), ZoneId.of("America/Sao_Paulo"));
        service = new RecurringTransactionService(recurringRepository, transactionRepository,
                accountAccessService, categoryRepository, userService, fixedClock,
                budgetAlertService);
        user = TestFixtures.user(1L);
        user.setName("Dona");
        editor = TestFixtures.user(2L);
        editor.setName("Editor");
        viewer = TestFixtures.user(3L);
        outsider = TestFixtures.user(4L);
        account = TestFixtures.account(5L, user);
        expenseCategory = TestFixtures.category(10L, user);
    }

    private void givenWritable(Account target, User who, AccountRole role) {
        given(accountAccessService.requireAccess(target.getId(), who, AccountRole.EDITOR))
                .willReturn(new AccountAccessService.AccountAccess(target, role));
    }

    private void stubCreateHappyPath() {
        given(userService.getAuthenticatedUser()).willReturn(user);
        givenWritable(account, user, AccountRole.OWNER);
        given(categoryRepository.findAvailableByIdForUser(10L, 1L))
                .willReturn(Optional.of(expenseCategory));
        given(recurringRepository.save(any(RecurringTransaction.class))).willAnswer(invocation -> {
            RecurringTransaction recurring = invocation.getArgument(0);
            recurring.setId(100L);
            return recurring;
        });
        given(transactionRepository.findReferenceMonthsByRecurringId(100L)).willReturn(List.of());
    }

    // ---------- create + geração imediata ----------

    @Test
    @DisplayName("criar: dia já passou neste mês gera a ocorrência na hora")
    void create_whenDayAlreadyPassed_generatesCurrentMonthOccurrence() {
        stubCreateHappyPath();

        RecurringTransactionResponse response =
                service.create(TestFixtures.recurringRequest(5L, 10L));

        ArgumentCaptor<Transaction> captor = ArgumentCaptor.forClass(Transaction.class);
        verify(transactionRepository).save(captor.capture());
        assertThat(captor.getValue().getDate()).isEqualTo(LocalDate.of(2026, 3, 10));
        assertThat(captor.getValue().getReferenceMonth()).isEqualTo("2026-03");
        assertThat(captor.getValue().getAmount()).isEqualByComparingTo("100.00");
        assertThat(response.startMonth()).isEqualTo("2026-03");
        assertThat(response.nextOccurrence()).isEqualTo(LocalDate.of(2026, 4, 10));
        assertThat(response.createdByName()).isEqualTo("Dona");
        assertThat(response.accountRole()).isEqualTo(AccountRole.OWNER);
        // Ocorrência gerada passa pela checagem centralizada de alertas.
        verify(budgetAlertService).checkAfterExpenseChange(eq(user), anyCollection());
    }

    @Test
    @DisplayName("criar: dia ainda não chegou não gera nada e próxima ocorrência é neste mês")
    void create_whenDayNotYetReached_generatesNothing() {
        stubCreateHappyPath();
        RecurringTransactionRequest request = new RecurringTransactionRequest(
                5L, 10L, TransactionType.EXPENSE, new BigDecimal("100.00"),
                "Assinatura", 20, null, null);

        RecurringTransactionResponse response = service.create(request);

        verify(transactionRepository, never()).save(any(Transaction.class));
        assertThat(response.nextOccurrence()).isEqualTo(LocalDate.of(2026, 3, 20));
    }

    @Test
    @DisplayName("criar: mês inicial passado faz catch-up de todos os meses vencidos")
    void create_withPastStartMonth_generatesAllDueMonths() {
        stubCreateHappyPath();
        RecurringTransactionRequest request = new RecurringTransactionRequest(
                5L, 10L, TransactionType.EXPENSE, new BigDecimal("100.00"),
                "Assinatura", 10, "2026-01", null);

        service.create(request);

        ArgumentCaptor<Transaction> captor = ArgumentCaptor.forClass(Transaction.class);
        verify(transactionRepository, times(3)).save(captor.capture());
        assertThat(captor.getAllValues())
                .extracting(Transaction::getReferenceMonth)
                .containsExactly("2026-01", "2026-02", "2026-03");
    }

    @Test
    @DisplayName("criar: tipo divergente do tipo da categoria falha")
    void create_withMismatchedCategoryType_throwsBusinessException() {
        given(userService.getAuthenticatedUser()).willReturn(user);
        givenWritable(account, user, AccountRole.OWNER);
        given(categoryRepository.findAvailableByIdForUser(10L, 1L))
                .willReturn(Optional.of(expenseCategory));
        RecurringTransactionRequest request = new RecurringTransactionRequest(
                5L, 10L, TransactionType.INCOME, new BigDecimal("100.00"),
                "Salário", 10, null, null);

        assertThatThrownBy(() -> service.create(request))
                .isInstanceOf(BusinessException.class);
        verify(recurringRepository, never()).save(any());
    }

    @Test
    @DisplayName("criar: conta de terceiro responde 404")
    void create_withOutsiderAccount_throwsNotFound() {
        given(userService.getAuthenticatedUser()).willReturn(user);
        given(accountAccessService.requireAccess(5L, user, AccountRole.EDITOR))
                .willThrow(new ResourceNotFoundException("Conta", 5L));

        assertThatThrownBy(() -> service.create(TestFixtures.recurringRequest(5L, 10L)))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("criar: categoria fora do livro-caixa da conta responde 404")
    void create_withCategoryOutsideAccountBook_throwsNotFound() {
        given(userService.getAuthenticatedUser()).willReturn(user);
        givenWritable(account, user, AccountRole.OWNER);
        given(categoryRepository.findAvailableByIdForUser(10L, 1L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.create(TestFixtures.recurringRequest(5L, 10L)))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("criar: editor cria regra na conta da dona com categoria dela, alerta vai para ela")
    void create_editorOnSharedAccount_usesOwnerCategoryAndAlertsOwner() {
        given(userService.getAuthenticatedUser()).willReturn(editor);
        givenWritable(account, editor, AccountRole.EDITOR);
        // A busca de categoria é pelo dono da conta (1), não pelo
        // editor (2): é o livro-caixa da conta.
        given(categoryRepository.findAvailableByIdForUser(10L, 1L))
                .willReturn(Optional.of(expenseCategory));
        given(recurringRepository.save(any(RecurringTransaction.class))).willAnswer(invocation -> {
            RecurringTransaction recurring = invocation.getArgument(0);
            recurring.setId(100L);
            return recurring;
        });
        given(transactionRepository.findReferenceMonthsByRecurringId(100L)).willReturn(List.of());

        RecurringTransactionResponse response =
                service.create(TestFixtures.recurringRequest(5L, 10L));

        assertThat(response.createdByName()).isEqualTo("Editor");
        assertThat(response.accountRole()).isEqualTo(AccountRole.EDITOR);
        ArgumentCaptor<Transaction> captor = ArgumentCaptor.forClass(Transaction.class);
        verify(transactionRepository).save(captor.capture());
        assertThat(captor.getValue().getCreatedBy()).isEqualTo(editor);
        // A despesa caiu na conta da dona: quem pode ser alertado do
        // orçamento é ela, não o editor que criou a regra.
        verify(budgetAlertService).checkAfterExpenseChange(eq(user), anyCollection());
    }

    @Test
    @DisplayName("criar: categoria própria do editor não entra na conta compartilhada (404)")
    void create_editorWithOwnCategory_throwsNotFound() {
        Category editorCategory = TestFixtures.category(20L, editor);
        given(userService.getAuthenticatedUser()).willReturn(editor);
        givenWritable(account, editor, AccountRole.EDITOR);
        // Categoria 20 é do editor: buscando pelo dono da conta, ela
        // simplesmente não existe.
        given(categoryRepository.findAvailableByIdForUser(20L, 1L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.create(TestFixtures.recurringRequest(5L, 20L)))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Categoria com id 20 não encontrado.");
        verify(recurringRepository, never()).save(any());
        assertThat(editorCategory.getUser()).isEqualTo(editor);
    }

    @Test
    @DisplayName("criar: leitor não cria regra (403)")
    void create_viewer_throwsForbidden() {
        given(userService.getAuthenticatedUser()).willReturn(viewer);
        given(accountAccessService.requireAccess(5L, viewer, AccountRole.EDITOR))
                .willThrow(new ForbiddenException("sem permissão"));

        assertThatThrownBy(() -> service.create(TestFixtures.recurringRequest(5L, 10L)))
                .isInstanceOf(ForbiddenException.class);
        verify(recurringRepository, never()).save(any());
    }

    @Test
    @DisplayName("criar: conta própria inativa falha")
    void create_inactiveOwnAccount_throwsBusinessException() {
        account.setActive(false);
        given(userService.getAuthenticatedUser()).willReturn(user);
        givenWritable(account, user, AccountRole.OWNER);

        assertThatThrownBy(() -> service.create(TestFixtures.recurringRequest(5L, 10L)))
                .isInstanceOf(BusinessException.class)
                .hasMessage("A conta selecionada está inativa.");
        verify(recurringRepository, never()).save(any());
    }

    // ---------- geração preguiçosa ----------

    @Test
    @DisplayName("geração: meses já gerados são pulados (idempotência)")
    void generateDue_whenMonthsAlreadyGenerated_skipsThem() {
        RecurringTransaction recurring = TestFixtures.recurring(user, account, expenseCategory);
        recurring.setId(100L);
        recurring.setStartMonth("2026-01");
        given(recurringRepository.findActiveVisibleToUser(1L)).willReturn(List.of(recurring));
        given(transactionRepository.findReferenceMonthsByRecurringId(100L))
                .willReturn(List.of("2026-01", "2026-02"));

        service.generateDue(user);

        ArgumentCaptor<Transaction> captor = ArgumentCaptor.forClass(Transaction.class);
        verify(transactionRepository, times(1)).save(captor.capture());
        assertThat(captor.getValue().getReferenceMonth()).isEqualTo("2026-03");
    }

    @Test
    @DisplayName("geração: dia 31 em fevereiro cai no último dia do mês")
    void generateDue_withDay31InFebruary_usesLastDayOfMonth() {
        RecurringTransaction recurring = TestFixtures.recurring(user, account, expenseCategory);
        recurring.setId(100L);
        recurring.setDayOfMonth(31);
        recurring.setStartMonth("2026-02");
        given(recurringRepository.findActiveVisibleToUser(1L)).willReturn(List.of(recurring));
        given(transactionRepository.findReferenceMonthsByRecurringId(100L)).willReturn(List.of());

        service.generateDue(user);

        // 2026 não é bissexto: fevereiro termina dia 28, e a
        // ocorrência de março (dia 31) ainda não venceu em 15/03.
        // Logo, só uma transação é gerada, datada de 28/02.
        ArgumentCaptor<Transaction> captor = ArgumentCaptor.forClass(Transaction.class);
        verify(transactionRepository, times(1)).save(captor.capture());
        assertThat(captor.getValue().getDate()).isEqualTo(LocalDate.of(2026, 2, 28));
        assertThat(captor.getValue().getReferenceMonth()).isEqualTo("2026-02");
    }

    @Test
    @DisplayName("geração: sem regra ativa visível, nada é gerado")
    void generateDue_withNoActiveRules_generatesNothing() {
        given(recurringRepository.findActiveVisibleToUser(1L)).willReturn(List.of());

        service.generateDue(user);

        verify(transactionRepository, never()).save(any(Transaction.class));
    }

    @Test
    @DisplayName("geração: visita do leitor materializa a ocorrência da dona, com autoria dela")
    void generateDue_viewerVisit_generatesOwnerOccurrenceWithOwnerAsAuthor() {
        RecurringTransaction recurring = TestFixtures.recurring(user, account, expenseCategory);
        recurring.setId(100L);
        // A consulta é pelas contas que o leitor enxerga: a regra da
        // dona entra mesmo ele não sendo o autor dela.
        given(recurringRepository.findActiveVisibleToUser(3L)).willReturn(List.of(recurring));
        given(transactionRepository.findReferenceMonthsByRecurringId(100L)).willReturn(List.of());

        service.generateDue(viewer);

        ArgumentCaptor<Transaction> captor = ArgumentCaptor.forClass(Transaction.class);
        verify(transactionRepository).save(captor.capture());
        assertThat(captor.getValue().getCreatedBy()).isEqualTo(user);
        assertThat(captor.getValue().getAccount()).isEqualTo(account);
        // Alerta de orçamento é da dona da conta, não do leitor.
        verify(budgetAlertService).checkAfterExpenseChange(eq(user), anyCollection());
    }

    @Test
    @DisplayName("geração: visita do editor também materializa a ocorrência da dona")
    void generateDue_editorVisit_generatesOwnerOccurrence() {
        RecurringTransaction recurring = TestFixtures.recurring(user, account, expenseCategory);
        recurring.setId(100L);
        given(recurringRepository.findActiveVisibleToUser(2L)).willReturn(List.of(recurring));
        given(transactionRepository.findReferenceMonthsByRecurringId(100L)).willReturn(List.of());

        service.generateDue(editor);

        ArgumentCaptor<Transaction> captor = ArgumentCaptor.forClass(Transaction.class);
        verify(transactionRepository).save(captor.capture());
        assertThat(captor.getValue().getCreatedBy()).isEqualTo(user);
        verify(budgetAlertService).checkAfterExpenseChange(eq(user), anyCollection());
    }

    @Test
    @DisplayName("listar: dispara a geração e devolve próxima ocorrência")
    void listAll_triggersGenerationAndReturnsNextOccurrence() {
        RecurringTransaction recurring = TestFixtures.recurring(user, account, expenseCategory);
        recurring.setId(100L);
        given(userService.getAuthenticatedUser()).willReturn(user);
        given(recurringRepository.findActiveVisibleToUser(1L)).willReturn(List.of(recurring));
        given(transactionRepository.findReferenceMonthsByRecurringId(100L))
                .willReturn(List.of("2026-03"));
        given(accountAccessService.rolesByAccountId(user))
                .willReturn(Map.of(5L, AccountRole.OWNER));
        given(recurringRepository.findVisibleToUser(1L)).willReturn(List.of(recurring));

        List<RecurringTransactionResponse> result = service.listAll();

        assertThat(result).hasSize(1);
        assertThat(result.get(0).nextOccurrence()).isEqualTo(LocalDate.of(2026, 4, 10));
        assertThat(result.get(0).accountRole()).isEqualTo(AccountRole.OWNER);
        verify(transactionRepository, never()).save(any(Transaction.class));
    }

    @Test
    @DisplayName("listar: leitor vê a regra da dona com papel VIEWER e autoria dela")
    void listAll_viewerSeesOwnerRule() {
        RecurringTransaction recurring = TestFixtures.recurring(user, account, expenseCategory);
        recurring.setId(100L);
        given(userService.getAuthenticatedUser()).willReturn(viewer);
        given(recurringRepository.findActiveVisibleToUser(3L)).willReturn(List.of());
        given(accountAccessService.rolesByAccountId(viewer))
                .willReturn(Map.of(5L, AccountRole.VIEWER));
        given(recurringRepository.findVisibleToUser(3L)).willReturn(List.of(recurring));

        List<RecurringTransactionResponse> result = service.listAll();

        assertThat(result).hasSize(1);
        assertThat(result.get(0).accountRole()).isEqualTo(AccountRole.VIEWER);
        assertThat(result.get(0).createdByName()).isEqualTo("Dona");
    }

    // ---------- update / delete ----------

    @Test
    @DisplayName("editar: editor pausa a regra da dona (active=false), sem gerar ocorrência")
    void update_editorPausesOwnerRule() {
        RecurringTransaction recurring = TestFixtures.recurring(user, account, expenseCategory);
        recurring.setId(100L);
        given(userService.getAuthenticatedUser()).willReturn(editor);
        given(recurringRepository.findByIdWithDetails(100L)).willReturn(Optional.of(recurring));
        given(accountAccessService.roleIn(account, editor)).willReturn(AccountRole.EDITOR);
        givenWritable(account, editor, AccountRole.EDITOR);
        given(categoryRepository.findAvailableByIdForUser(10L, 1L))
                .willReturn(Optional.of(expenseCategory));
        given(recurringRepository.save(recurring)).willReturn(recurring);
        RecurringTransactionRequest request = new RecurringTransactionRequest(
                5L, 10L, TransactionType.EXPENSE, new BigDecimal("100.00"),
                "Assinatura", 10, null, false);

        RecurringTransactionResponse response = service.update(100L, request);

        assertThat(response.active()).isFalse();
        assertThat(response.nextOccurrence()).isNull();
        assertThat(response.accountRole()).isEqualTo(AccountRole.EDITOR);
        verify(transactionRepository, never()).save(any(Transaction.class));
    }

    @Test
    @DisplayName("editar: repontar para outra conta exige editor nos dois lados e funciona com os dois")
    void update_repointToOwnAccountWithEditorOnBothSides() {
        Account editorAccount = TestFixtures.account(6L, editor);
        Category editorCategory = TestFixtures.category(20L, editor);
        RecurringTransaction recurring = TestFixtures.recurring(user, account, expenseCategory);
        recurring.setId(100L);
        given(userService.getAuthenticatedUser()).willReturn(editor);
        given(recurringRepository.findByIdWithDetails(100L)).willReturn(Optional.of(recurring));
        given(accountAccessService.roleIn(account, editor)).willReturn(AccountRole.EDITOR);
        givenWritable(editorAccount, editor, AccountRole.OWNER);
        // Repontada, a categoria passa a ser do livro-caixa da conta
        // nova: a do editor, dono dela.
        given(categoryRepository.findAvailableByIdForUser(20L, 2L))
                .willReturn(Optional.of(editorCategory));
        given(recurringRepository.save(recurring)).willReturn(recurring);
        given(transactionRepository.findReferenceMonthsByRecurringId(100L))
                .willReturn(List.of("2026-03"));

        RecurringTransactionResponse response =
                service.update(100L, TestFixtures.recurringRequest(6L, 20L));

        assertThat(recurring.getAccount()).isEqualTo(editorAccount);
        assertThat(response.accountRole()).isEqualTo(AccountRole.OWNER);
    }

    @Test
    @DisplayName("editar: repontar para conta onde é só leitor falha com 403")
    void update_repointToViewerAccount_throwsForbidden() {
        RecurringTransaction recurring = TestFixtures.recurring(user, account, expenseCategory);
        recurring.setId(100L);
        given(userService.getAuthenticatedUser()).willReturn(editor);
        given(recurringRepository.findByIdWithDetails(100L)).willReturn(Optional.of(recurring));
        given(accountAccessService.roleIn(account, editor)).willReturn(AccountRole.EDITOR);
        given(accountAccessService.requireAccess(6L, editor, AccountRole.EDITOR))
                .willThrow(new ForbiddenException("sem permissão"));

        assertThatThrownBy(() -> service.update(100L, TestFixtures.recurringRequest(6L, 10L)))
                .isInstanceOf(ForbiddenException.class);
        verify(recurringRepository, never()).save(any());
    }

    @Test
    @DisplayName("editar: leitor não edita nem pausa regra (403)")
    void update_viewer_throwsForbidden() {
        RecurringTransaction recurring = TestFixtures.recurring(user, account, expenseCategory);
        recurring.setId(100L);
        given(userService.getAuthenticatedUser()).willReturn(viewer);
        given(recurringRepository.findByIdWithDetails(100L)).willReturn(Optional.of(recurring));
        given(accountAccessService.roleIn(account, viewer)).willReturn(AccountRole.VIEWER);

        assertThatThrownBy(() -> service.update(100L, TestFixtures.recurringRequest(5L, 10L)))
                .isInstanceOf(ForbiddenException.class);
        verify(recurringRepository, never()).save(any());
    }

    @Test
    @DisplayName("editar: terceiro recebe 404, sem vazar a regra")
    void update_outsider_throwsNotFound() {
        RecurringTransaction recurring = TestFixtures.recurring(user, account, expenseCategory);
        recurring.setId(100L);
        given(userService.getAuthenticatedUser()).willReturn(outsider);
        given(recurringRepository.findByIdWithDetails(100L)).willReturn(Optional.of(recurring));
        given(accountAccessService.roleIn(account, outsider)).willReturn(null);

        assertThatThrownBy(() -> service.update(100L, TestFixtures.recurringRequest(5L, 10L)))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Transação recorrente com id 100 não encontrado.");
        verify(recurringRepository, never()).save(any());
    }

    @Test
    @DisplayName("excluir: editor exclui a regra da dona")
    void delete_editorDeletesOwnerRule() {
        RecurringTransaction recurring = TestFixtures.recurring(user, account, expenseCategory);
        recurring.setId(100L);
        given(userService.getAuthenticatedUser()).willReturn(editor);
        given(recurringRepository.findByIdWithDetails(100L)).willReturn(Optional.of(recurring));
        given(accountAccessService.roleIn(account, editor)).willReturn(AccountRole.EDITOR);

        service.delete(100L);

        verify(recurringRepository).delete(recurring);
    }

    @Test
    @DisplayName("excluir: leitor não exclui regra (403)")
    void delete_viewer_throwsForbidden() {
        RecurringTransaction recurring = TestFixtures.recurring(user, account, expenseCategory);
        recurring.setId(100L);
        given(userService.getAuthenticatedUser()).willReturn(viewer);
        given(recurringRepository.findByIdWithDetails(100L)).willReturn(Optional.of(recurring));
        given(accountAccessService.roleIn(account, viewer)).willReturn(AccountRole.VIEWER);

        assertThatThrownBy(() -> service.delete(100L))
                .isInstanceOf(ForbiddenException.class);
        verify(recurringRepository, never()).delete(any());
    }

    @Test
    @DisplayName("excluir: regra de terceiro ou inexistente responde 404")
    void delete_outsiderOrMissing_throwsNotFound() {
        given(userService.getAuthenticatedUser()).willReturn(outsider);
        given(recurringRepository.findByIdWithDetails(100L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.delete(100L))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    // ---------- limpeza da revogação ----------

    @Test
    @DisplayName("limpeza: desativa as regras do convidado na conta e devolve quantas foram")
    void deactivateRulesCreatedByGuest_delegatesToRepository() {
        given(recurringRepository.deactivateByAccountIdAndCreatedById(5L, 2L)).willReturn(2);

        int deactivated = service.deactivateRulesCreatedByGuest(5L, 2L);

        assertThat(deactivated).isEqualTo(2);
        verify(recurringRepository).deactivateByAccountIdAndCreatedById(5L, 2L);
    }

    @Test
    @DisplayName("geração: regras de donos diferentes geram juntas e alertam cada dono")
    void generateDue_rulesFromDifferentOwners_alertsEachOwner() {
        Account editorAccount = TestFixtures.account(6L, editor);
        Category editorCategory = TestFixtures.category(20L, editor);
        RecurringTransaction ownerRule = TestFixtures.recurring(user, account, expenseCategory);
        ownerRule.setId(100L);
        RecurringTransaction editorRule =
                TestFixtures.recurring(editor, editorAccount, editorCategory);
        editorRule.setId(101L);
        // O editor enxerga a conjunta (regra da dona) e a conta dele.
        given(recurringRepository.findActiveVisibleToUser(2L))
                .willReturn(List.of(ownerRule, editorRule));
        given(transactionRepository.findReferenceMonthsByRecurringId(100L)).willReturn(List.of());
        given(transactionRepository.findReferenceMonthsByRecurringId(101L)).willReturn(List.of());

        service.generateDue(editor);

        verify(transactionRepository, times(2)).save(any(Transaction.class));
        verify(budgetAlertService).checkAfterExpenseChange(eq(user), anyCollection());
        verify(budgetAlertService).checkAfterExpenseChange(eq(editor), anyCollection());
    }

    @Test
    @DisplayName("listar: regra de conta própria inativa continua visível para a dona")
    void listAll_ownInactiveAccountRule_stillVisibleToOwner() {
        account.setActive(false);
        RecurringTransaction recurring = TestFixtures.recurring(user, account, expenseCategory);
        recurring.setId(100L);
        given(userService.getAuthenticatedUser()).willReturn(user);
        given(recurringRepository.findActiveVisibleToUser(1L)).willReturn(List.of());
        given(accountAccessService.rolesByAccountId(user)).willReturn(Map.of());
        given(recurringRepository.findVisibleToUser(1L)).willReturn(List.of(recurring));

        List<RecurringTransactionResponse> result = service.listAll();

        assertThat(result).hasSize(1);
        assertThat(result.get(0).accountRole()).isEqualTo(AccountRole.OWNER);
    }
}
