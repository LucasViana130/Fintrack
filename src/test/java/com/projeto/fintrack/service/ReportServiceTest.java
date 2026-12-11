package com.projeto.fintrack.service;

import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.enums.TransactionType;
import com.projeto.fintrack.domain.exception.BusinessException;
import com.projeto.fintrack.dto.response.BalanceEvolutionResponse;
import com.projeto.fintrack.dto.response.CategoryReportResponse;
import com.projeto.fintrack.dto.response.MonthlySummaryResponse;
import com.projeto.fintrack.repository.TransactionRepository;
import com.projeto.fintrack.support.TestFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

/**
 * Testes unitários do {@link ReportService} (repositório mockado).
 *
 * <p>O relógio é fixo em 15/03/2026 — é para isso que o {@link Clock}
 * injetável da Fase 1 existe: o relatório de "últimos 12 meses" depende
 * da data atual, e teste que depende do dia em que roda quebra sozinho
 * na virada do mês. Com o relógio congelado, o resultado é sempre o mesmo.
 */
@ExtendWith(MockitoExtension.class)
class ReportServiceTest {

    @Mock
    private TransactionRepository transactionRepository;
    @Mock
    private UserService userService;

    private ReportService service;
    private User user;

    @BeforeEach
    void setUp() {
        Clock fixedClock = Clock.fixed(
                Instant.parse("2026-03-15T12:00:00Z"), ZoneId.of("America/Sao_Paulo"));
        service = new ReportService(transactionRepository, userService, fixedClock);
        user = TestFixtures.user(1L);
    }

    // ---------- getMonthlySummary ----------

    @Test
    @DisplayName("resumo mensal: saldo é receita menos despesa do período")
    void getMonthlySummary_withIncomeAndExpense_balanceIsIncomeMinusExpense() {
        given(userService.getAuthenticatedUser()).willReturn(user);
        // Março/2026 = [01/03, 01/04): intervalo semiaberto, que usa o índice.
        given(transactionRepository.sumByUserAndTypeAndPeriod(
                1L, TransactionType.INCOME, LocalDate.of(2026, 3, 1), LocalDate.of(2026, 4, 1)))
                .willReturn(new BigDecimal("5000.00"));
        given(transactionRepository.sumByUserAndTypeAndPeriod(
                1L, TransactionType.EXPENSE, LocalDate.of(2026, 3, 1), LocalDate.of(2026, 4, 1)))
                .willReturn(new BigDecimal("3200.00"));

        MonthlySummaryResponse result = service.getMonthlySummary(2026, 3);

        assertThat(result.year()).isEqualTo(2026);
        assertThat(result.month()).isEqualTo(3);
        assertThat(result.totalIncome()).isEqualByComparingTo("5000.00");
        assertThat(result.totalExpense()).isEqualByComparingTo("3200.00");
        assertThat(result.balance()).isEqualByComparingTo("1800.00");
    }

    @Test
    @DisplayName("mês sem movimento devolve zeros")
    void getMonthlySummary_monthWithoutTransactions_returnsZeros() {
        given(userService.getAuthenticatedUser()).willReturn(user);
        given(transactionRepository.sumByUserAndTypeAndPeriod(
                1L, TransactionType.INCOME, LocalDate.of(2026, 2, 1), LocalDate.of(2026, 3, 1)))
                .willReturn(BigDecimal.ZERO);
        given(transactionRepository.sumByUserAndTypeAndPeriod(
                1L, TransactionType.EXPENSE, LocalDate.of(2026, 2, 1), LocalDate.of(2026, 3, 1)))
                .willReturn(BigDecimal.ZERO);

        MonthlySummaryResponse result = service.getMonthlySummary(2026, 2);

        assertThat(result.totalIncome()).isEqualByComparingTo("0");
        assertThat(result.totalExpense()).isEqualByComparingTo("0");
        assertThat(result.balance()).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("despesa maior que a receita gera saldo negativo")
    void getMonthlySummary_expenseGreaterThanIncome_negativeBalance() {
        given(userService.getAuthenticatedUser()).willReturn(user);
        given(transactionRepository.sumByUserAndTypeAndPeriod(
                1L, TransactionType.INCOME, LocalDate.of(2026, 3, 1), LocalDate.of(2026, 4, 1)))
                .willReturn(new BigDecimal("1000.00"));
        given(transactionRepository.sumByUserAndTypeAndPeriod(
                1L, TransactionType.EXPENSE, LocalDate.of(2026, 3, 1), LocalDate.of(2026, 4, 1)))
                .willReturn(new BigDecimal("1500.00"));

        assertThat(service.getMonthlySummary(2026, 3).balance())
                .isEqualByComparingTo("-500.00");
    }

    // ---------- getExpensesByCategory ----------

    @Test
    @DisplayName("percentuais por categoria somam 100 (50, 30 e 20)")
    void getExpensesByCategory_threeCategories_percentagesAreProportional() {
        LocalDate start = LocalDate.of(2026, 3, 1);
        LocalDate end = LocalDate.of(2026, 3, 31);
        given(userService.getAuthenticatedUser()).willReturn(user);
        given(transactionRepository.sumExpensesByCategory(1L, start, end)).willReturn(List.of(
                row(1L, "Moradia", "#795548", "500.00"),
                row(2L, "Alimentação", "#F44336", "300.00"),
                row(3L, "Transporte", "#FF9800", "200.00")));

        List<CategoryReportResponse> result = service.getExpensesByCategory(start, end);

        assertThat(result).extracting(CategoryReportResponse::categoryName)
                .containsExactly("Moradia", "Alimentação", "Transporte");
        assertThat(result).extracting(CategoryReportResponse::percentage)
                .containsExactly(50.0, 30.0, 20.0);
        assertThat(result.get(0).total()).isEqualByComparingTo("500.00");
    }

    @Test
    @DisplayName("três categorias iguais: 33,33% cada (arredondamento documentado)")
    void getExpensesByCategory_threeEqualCategories_eachIs33Point33() {
        // Comportamento atual, registrado de propósito: cada percentual é
        // arredondado isoladamente (33,33), então a soma dá 99,99 e não
        // 100. Se um dia isso mudar, este teste aponta a mudança.
        LocalDate start = LocalDate.of(2026, 3, 1);
        LocalDate end = LocalDate.of(2026, 3, 31);
        given(userService.getAuthenticatedUser()).willReturn(user);
        given(transactionRepository.sumExpensesByCategory(1L, start, end)).willReturn(List.of(
                row(1L, "A", "#111111", "100.00"),
                row(2L, "B", "#222222", "100.00"),
                row(3L, "C", "#333333", "100.00")));

        List<CategoryReportResponse> result = service.getExpensesByCategory(start, end);

        assertThat(result).extracting(CategoryReportResponse::percentage)
                .containsExactly(33.33, 33.33, 33.33);
    }

    @Test
    @DisplayName("total zero devolve percentual 0 sem erro de divisão")
    void getExpensesByCategory_zeroTotal_percentageIsZero() {
        LocalDate start = LocalDate.of(2026, 3, 1);
        LocalDate end = LocalDate.of(2026, 3, 31);
        given(userService.getAuthenticatedUser()).willReturn(user);
        given(transactionRepository.sumExpensesByCategory(1L, start, end))
                .willReturn(List.<Object[]>of(row(1L, "Moradia", "#795548", "0.00")));

        List<CategoryReportResponse> result = service.getExpensesByCategory(start, end);

        assertThat(result).hasSize(1);
        assertThat(result.get(0).percentage()).isZero();
    }

    @Test
    @DisplayName("período sem despesas devolve lista vazia")
    void getExpensesByCategory_noExpenses_returnsEmptyList() {
        LocalDate start = LocalDate.of(2026, 3, 1);
        LocalDate end = LocalDate.of(2026, 3, 31);
        given(userService.getAuthenticatedUser()).willReturn(user);
        given(transactionRepository.sumExpensesByCategory(1L, start, end)).willReturn(List.of());

        assertThat(service.getExpensesByCategory(start, end)).isEmpty();
    }

    @Test
    @DisplayName("data inicial posterior à final é rejeitada")
    void getExpensesByCategory_startAfterEnd_throwsBusinessException() {
        assertThatThrownBy(() -> service.getExpensesByCategory(
                LocalDate.of(2026, 3, 31), LocalDate.of(2026, 3, 1)))
                .isInstanceOf(BusinessException.class)
                .hasMessage("startDate deve ser anterior ou igual a endDate.");
    }

    // ---------- getBalanceEvolution ----------

    @Test
    @DisplayName("evolução sempre devolve 12 meses em ordem, com zeros nos meses sem movimento")
    void getBalanceEvolution_sparseData_returnsTwelveMonthsWithZeros() {
        given(userService.getAuthenticatedUser()).willReturn(user);
        // Relógio em mar/2026: a janela é abr/2025..mar/2026. Só dois
        // meses têm movimento; os outros dez entram preenchidos com zero.
        given(transactionRepository.findMonthlyEvolution(1L, LocalDate.of(2025, 4, 1)))
                .willReturn(List.of(
                        evolutionRow(2025, 12, "1000.00", "150.00"),
                        evolutionRow(2026, 3, "5000.00", "3200.00")));

        List<BalanceEvolutionResponse> result = service.getBalanceEvolution();

        assertThat(result).hasSize(12);
        assertThat(result.get(0).year()).isEqualTo(2025);
        assertThat(result.get(0).month()).isEqualTo(4);
        assertThat(result.get(11).year()).isEqualTo(2026);
        assertThat(result.get(11).month()).isEqualTo(3);
        // Mês sem movimento: tudo zero, mas presente na lista (o gráfico
        // do frontend depende de não haver buracos na série).
        BalanceEvolutionResponse emptyMonth = result.get(1);
        assertThat(emptyMonth.income()).isEqualByComparingTo("0");
        assertThat(emptyMonth.expense()).isEqualByComparingTo("0");
        assertThat(emptyMonth.balance()).isEqualByComparingTo("0");
        // Balance é o resultado DO MÊS (receita - despesa), não acumulado.
        BalanceEvolutionResponse december = result.get(8);
        assertThat(december.year()).isEqualTo(2025);
        assertThat(december.month()).isEqualTo(12);
        assertThat(december.balance()).isEqualByComparingTo("850.00");
        assertThat(result.get(11).balance()).isEqualByComparingTo("1800.00");
        verify(transactionRepository).findMonthlyEvolution(1L, LocalDate.of(2025, 4, 1));
    }

    @Test
    @DisplayName("virada de ano: com o relógio em janeiro, o primeiro mês cai no ano anterior")
    void getBalanceEvolution_clockInJanuary_firstMonthIsPreviousYear() {
        Clock januaryClock = Clock.fixed(
                Instant.parse("2026-01-20T12:00:00Z"), ZoneId.of("America/Sao_Paulo"));
        ReportService januaryService =
                new ReportService(transactionRepository, userService, januaryClock);
        given(userService.getAuthenticatedUser()).willReturn(user);
        given(transactionRepository.findMonthlyEvolution(1L, LocalDate.of(2025, 2, 1)))
                .willReturn(List.of());

        List<BalanceEvolutionResponse> result = januaryService.getBalanceEvolution();

        assertThat(result).hasSize(12);
        assertThat(result.get(0).year()).isEqualTo(2025);
        assertThat(result.get(0).month()).isEqualTo(2);
        assertThat(result.get(11).year()).isEqualTo(2026);
        assertThat(result.get(11).month()).isEqualTo(1);
        assertThat(result).allSatisfy(month ->
                assertThat(month.balance()).isEqualByComparingTo("0"));
    }

    /** Linha crua como o repositório devolve: [id, nome, cor, total]. */
    private Object[] row(Long id, String name, String color, String total) {
        return new Object[]{id, name, color, new BigDecimal(total)};
    }

    /** Linha crua da evolução: [ano, mês, receita, despesa]. */
    private Object[] evolutionRow(int year, int month, String income, String expense) {
        return new Object[]{year, month, new BigDecimal(income), new BigDecimal(expense)};
    }
}
