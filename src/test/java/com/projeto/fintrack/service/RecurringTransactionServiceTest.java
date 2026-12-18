package com.projeto.fintrack.service;

import com.projeto.fintrack.domain.entity.Account;
import com.projeto.fintrack.domain.entity.Category;
import com.projeto.fintrack.domain.entity.RecurringTransaction;
import com.projeto.fintrack.domain.entity.Transaction;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.enums.TransactionType;
import com.projeto.fintrack.domain.exception.BusinessException;
import com.projeto.fintrack.domain.exception.ResourceNotFoundException;
import com.projeto.fintrack.dto.request.RecurringTransactionRequest;
import com.projeto.fintrack.dto.response.RecurringTransactionResponse;
import com.projeto.fintrack.repository.AccountRepository;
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
 */
@ExtendWith(MockitoExtension.class)
class RecurringTransactionServiceTest {

    @Mock
    private RecurringTransactionRepository recurringRepository;
    @Mock
    private TransactionRepository transactionRepository;
    @Mock
    private AccountRepository accountRepository;
    @Mock
    private CategoryRepository categoryRepository;
    @Mock
    private UserService userService;
    @Mock
    private BudgetAlertService budgetAlertService;

    private RecurringTransactionService service;
    private User user;
    private Account account;
    private Category expenseCategory;

    @BeforeEach
    void setUp() {
        Clock fixedClock = Clock.fixed(
                Instant.parse("2026-03-15T12:00:00Z"), ZoneId.of("America/Sao_Paulo"));
        service = new RecurringTransactionService(recurringRepository, transactionRepository,
                accountRepository, categoryRepository, userService, fixedClock, budgetAlertService);
        user = TestFixtures.user(1L);
        account = TestFixtures.account(5L, user);
        expenseCategory = TestFixtures.category(10L, user);
    }

    private void stubCreateHappyPath() {
        given(userService.getAuthenticatedUser()).willReturn(user);
        given(accountRepository.findByIdAndUserId(5L, 1L)).willReturn(Optional.of(account));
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
        given(accountRepository.findByIdAndUserId(5L, 1L)).willReturn(Optional.of(account));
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
    @DisplayName("criar: conta de outro usuário responde 404")
    void create_withOtherUsersAccount_throwsNotFound() {
        given(userService.getAuthenticatedUser()).willReturn(user);
        given(accountRepository.findByIdAndUserId(5L, 1L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.create(TestFixtures.recurringRequest(5L, 10L)))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("criar: categoria de outro usuário responde 404")
    void create_withOtherUsersCategory_throwsNotFound() {
        given(userService.getAuthenticatedUser()).willReturn(user);
        given(accountRepository.findByIdAndUserId(5L, 1L)).willReturn(Optional.of(account));
        given(categoryRepository.findAvailableByIdForUser(10L, 1L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.create(TestFixtures.recurringRequest(5L, 10L)))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    // ---------- geração preguiçosa ----------

    @Test
    @DisplayName("geração: meses já gerados são pulados (idempotência)")
    void generateDue_whenMonthsAlreadyGenerated_skipsThem() {
        RecurringTransaction recurring = TestFixtures.recurring(user, account, expenseCategory);
        recurring.setId(100L);
        recurring.setStartMonth("2026-01");
        given(recurringRepository.findByCreatedByIdAndActiveTrue(1L)).willReturn(List.of(recurring));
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
        given(recurringRepository.findByCreatedByIdAndActiveTrue(1L)).willReturn(List.of(recurring));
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
    @DisplayName("geração: regra pausada não gera (só ativas são consultadas)")
    void generateDue_withNoActiveRules_generatesNothing() {
        given(recurringRepository.findByCreatedByIdAndActiveTrue(1L)).willReturn(List.of());

        service.generateDue(user);

        verify(transactionRepository, never()).save(any(Transaction.class));
    }

    @Test
    @DisplayName("listar: dispara a geração e devolve próxima ocorrência")
    void listAll_triggersGenerationAndReturnsNextOccurrence() {
        RecurringTransaction recurring = TestFixtures.recurring(user, account, expenseCategory);
        recurring.setId(100L);
        given(userService.getAuthenticatedUser()).willReturn(user);
        given(recurringRepository.findByCreatedByIdAndActiveTrue(1L)).willReturn(List.of(recurring));
        given(transactionRepository.findReferenceMonthsByRecurringId(100L))
                .willReturn(List.of("2026-03"));
        given(recurringRepository.findByCreatedByIdOrderByDayOfMonthAscIdAsc(1L))
                .willReturn(List.of(recurring));

        List<RecurringTransactionResponse> result = service.listAll();

        assertThat(result).hasSize(1);
        assertThat(result.get(0).nextOccurrence()).isEqualTo(LocalDate.of(2026, 4, 10));
        verify(transactionRepository, never()).save(any(Transaction.class));
    }

    @Test
    @DisplayName("excluir: regra de outro usuário responde 404")
    void delete_withOtherUsersRule_throwsNotFound() {
        given(userService.getAuthenticatedUser()).willReturn(user);
        given(recurringRepository.findByIdAndCreatedById(100L, 1L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.delete(100L))
                .isInstanceOf(ResourceNotFoundException.class);
    }
}
