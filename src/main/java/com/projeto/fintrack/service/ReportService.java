package com.projeto.fintrack.service;

import com.projeto.fintrack.dto.response.BalanceEvolutionResponse;
import com.projeto.fintrack.dto.response.CategoryReportResponse;
import com.projeto.fintrack.dto.response.MonthlySummaryResponse;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.enums.AccountRole;
import com.projeto.fintrack.domain.enums.TransactionType;
import com.projeto.fintrack.domain.exception.BusinessException;
import com.projeto.fintrack.repository.TransactionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Relatórios financeiros, com a regra do compartilhamento.
 *
 * <p>Sem {@code accountId}, o relatório é <b>pessoal</b>: soma só as
 * contas de que a pessoa é dona, de qualquer autor — o gasto que o
 * editor lançou na conta conjunta entra no relatório do dono, e a
 * conta que compartilharam com a pessoa não mistura o dinheiro
 * conjunto com o pessoal dela. Com {@code accountId}, o relatório é
 * <b>daquela conta</b> (dono, editor e leitor podem pedir; terceiro
 * recebe 404, sem vazar que a conta existe). É assim que os dois
 * lados enxergam o gasto conjunto sem ele ser contado duas vezes
 * como dinheiro pessoal.
 */
@Service
@RequiredArgsConstructor
public class ReportService {

    private final TransactionRepository transactionRepository;
    private final AccountAccessService accountAccessService;
    private final UserService userService;
    private final Clock clock;

    @Transactional(readOnly = true)
    public MonthlySummaryResponse getMonthlySummary(int year, int month, Long accountId) {
        User user = userService.getAuthenticatedUser();
        requireAccountAccessIfFiltered(accountId, user);

        LocalDate start = YearMonth.of(year, month).atDay(1);
        LocalDate endExclusive = start.plusMonths(1);

        BigDecimal income = sumByType(user, accountId, TransactionType.INCOME, start, endExclusive);
        BigDecimal expense = sumByType(user, accountId, TransactionType.EXPENSE, start, endExclusive);

        return new MonthlySummaryResponse(year, month, income, expense, income.subtract(expense));
    }

    @Transactional(readOnly = true)
    public List<CategoryReportResponse> getExpensesByCategory(
            LocalDate startDate, LocalDate endDate, Long accountId) {
        if (startDate.isAfter(endDate)) {
            throw new BusinessException("startDate deve ser anterior ou igual a endDate.");
        }

        User user = userService.getAuthenticatedUser();
        requireAccountAccessIfFiltered(accountId, user);

        List<Object[]> results = accountId == null
                ? transactionRepository.sumExpensesByCategoryOwnAccounts(
                        user.getId(), startDate, endDate)
                : transactionRepository.sumExpensesByCategoryInAccount(
                        accountId, startDate, endDate);

        BigDecimal totalExpenses = results.stream()
                .map(row -> (BigDecimal) row[3])
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        return results.stream()
                .map(row -> {
                    Long categoryId = (Long) row[0];
                    String categoryName = (String) row[1];
                    String color = (String) row[2];
                    BigDecimal total = (BigDecimal) row[3];

                    double percentage = totalExpenses.compareTo(BigDecimal.ZERO) == 0
                            ? 0
                            : total.divide(totalExpenses, 4, RoundingMode.HALF_UP)
                            .multiply(BigDecimal.valueOf(100))
                            .doubleValue();

                    return new CategoryReportResponse(categoryId, categoryName, color, total, percentage);
                })
                .toList();
    }

    @Transactional(readOnly = true)
    public List<BalanceEvolutionResponse> getBalanceEvolution(Long accountId) {
        User user = userService.getAuthenticatedUser();
        requireAccountAccessIfFiltered(accountId, user);

        YearMonth current = YearMonth.now(clock);
        YearMonth first = current.minusMonths(11);
        LocalDate startDate = first.atDay(1);

        List<Object[]> rows = accountId == null
                ? transactionRepository.findMonthlyEvolutionOwnAccounts(user.getId(), startDate)
                : transactionRepository.findMonthlyEvolutionInAccount(accountId, startDate);

        Map<YearMonth, BalanceEvolutionResponse> byMonth = rows.stream()
                .collect(Collectors.toMap(
                        row -> YearMonth.of(((Number) row[0]).intValue(), ((Number) row[1]).intValue()),
                        row -> {
                            int year = ((Number) row[0]).intValue();
                            int month = ((Number) row[1]).intValue();
                            BigDecimal income = (BigDecimal) row[2];
                            BigDecimal expense = (BigDecimal) row[3];
                            return new BalanceEvolutionResponse(
                                    year, month, income, expense, income.subtract(expense));
                        }));

        return IntStream.range(0, 12)
                .mapToObj(first::plusMonths)
                .map(yearMonth -> byMonth.getOrDefault(yearMonth, new BalanceEvolutionResponse(
                        yearMonth.getYear(), yearMonth.getMonthValue(),
                        BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO)))
                .toList();
    }

    // Relatório filtrado numa conta exige pelo menos leitura nela:
    // dono, editor e leitor veem; terceiro (ou conta desativada para
    // convidado) recebe o 404 de sempre, sem vazar existência.
    private void requireAccountAccessIfFiltered(Long accountId, User user) {
        if (accountId != null) {
            accountAccessService.requireAccess(accountId, user, AccountRole.VIEWER);
        }
    }

    private BigDecimal sumByType(User user, Long accountId, TransactionType type,
                                 LocalDate start, LocalDate endExclusive) {
        return accountId == null
                ? transactionRepository.sumByOwnAccountsAndTypeAndPeriod(
                        user.getId(), type, start, endExclusive)
                : transactionRepository.sumByAccountAndTypeAndPeriod(
                        accountId, type, start, endExclusive);
    }
}
