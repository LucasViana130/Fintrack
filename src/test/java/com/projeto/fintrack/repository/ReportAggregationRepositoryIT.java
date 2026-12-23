package com.projeto.fintrack.repository;

import com.projeto.fintrack.domain.entity.Account;
import com.projeto.fintrack.domain.entity.Category;
import com.projeto.fintrack.domain.entity.RecurringTransaction;
import com.projeto.fintrack.domain.entity.Transaction;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.enums.ShareRole;
import com.projeto.fintrack.domain.enums.TransactionType;
import com.projeto.fintrack.support.AbstractRepositoryIT;
import com.projeto.fintrack.support.TestFixtures;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Testes de integração das agregações da fatia de relatórios e
 * alertas, contra PostgreSQL de verdade (Testcontainers + Flyway).
 *
 * <p>A regra que estas consultas precisam provar no banco, não no
 * mock: agregação pessoal soma as contas de que a pessoa é
 * <b>dona</b>, de qualquer autor — gasto do editor na conta conjunta
 * entra no relatório e no orçamento da dona, e nunca no pessoal do
 * editor. Se alguma consulta voltar a filtrar pelo autor, é aqui
 * que ela quebra.
 */
class ReportAggregationRepositoryIT extends AbstractRepositoryIT {

    private static final LocalDate MARCH_START = LocalDate.of(2026, 3, 1);
    private static final LocalDate APRIL_START = LocalDate.of(2026, 4, 1);
    private static final LocalDate MARCH_END = LocalDate.of(2026, 3, 31);

    @Autowired
    private TestEntityManager entityManager;
    @Autowired
    private TransactionRepository transactionRepository;
    @Autowired
    private RecurringTransactionRepository recurringRepository;

    private User persistUser(String name) {
        User user = TestFixtures.user();
        user.setName(name);
        return entityManager.persist(user);
    }

    private Transaction expense(User author, Account account, Category category, String amount) {
        Transaction transaction = TestFixtures.transaction(author, account, category);
        transaction.setAmount(new BigDecimal(amount));
        return entityManager.persist(transaction);
    }

    /**
     * Cenário comum: conta conjunta da dona com o editor, gasto dos
     * dois nela, receita do editor nela e um gasto privado do editor
     * na conta só dele. Tudo em março/2026.
     */
    private record Scenario(User owner, User editor, Account shared, Account editorOwn,
                            Category ownerCategory, Category editorCategory) {
    }

    private Scenario scenario() {
        User owner = persistUser("Dona");
        User editor = persistUser("Editor");

        Account shared = entityManager.persist(TestFixtures.account(owner));
        Category ownerCategory = entityManager.persist(TestFixtures.category(owner));
        Category ownerIncome = TestFixtures.category(owner);
        ownerIncome.setName("Salário");
        ownerIncome.setType(TransactionType.INCOME);
        entityManager.persist(ownerIncome);
        entityManager.persist(TestFixtures.accountShare(shared, editor, ShareRole.EDITOR));

        Account editorOwn = entityManager.persist(TestFixtures.account(editor));
        Category editorCategory = entityManager.persist(TestFixtures.category(editor));

        expense(owner, shared, ownerCategory, "150.00");
        expense(editor, shared, ownerCategory, "50.00");
        Transaction income = TestFixtures.transaction(editor, shared, ownerIncome);
        income.setType(TransactionType.INCOME);
        income.setAmount(new BigDecimal("1000.00"));
        entityManager.persist(income);
        expense(editor, editorOwn, editorCategory, "70.00");

        entityManager.flush();
        entityManager.clear();
        return new Scenario(owner, editor, shared, editorOwn, ownerCategory, editorCategory);
    }

    @Test
    @DisplayName("relatório pessoal soma contas próprias de qualquer autor e não mistura a compartilhada")
    void personalAggregations_sumOwnAccountsRegardlessOfAuthor() {
        Scenario s = scenario();

        // Dona: 150 dela + 50 do editor na conta conjunta.
        assertThat(transactionRepository.sumByOwnAccountsAndTypeAndPeriod(
                s.owner().getId(), TransactionType.EXPENSE, MARCH_START, APRIL_START))
                .isEqualByComparingTo("200.00");
        assertThat(transactionRepository.sumByOwnAccountsAndTypeAndPeriod(
                s.owner().getId(), TransactionType.INCOME, MARCH_START, APRIL_START))
                .isEqualByComparingTo("1000.00");
        // Editor: só os 70 da conta dele — o gasto conjunto não é
        // dinheiro pessoal dele, mesmo tendo lançado parte dele.
        assertThat(transactionRepository.sumByOwnAccountsAndTypeAndPeriod(
                s.editor().getId(), TransactionType.EXPENSE, MARCH_START, APRIL_START))
                .isEqualByComparingTo("70.00");
        assertThat(transactionRepository.sumByOwnAccountsAndTypeAndPeriod(
                s.editor().getId(), TransactionType.INCOME, MARCH_START, APRIL_START))
                .isEqualByComparingTo("0");

        List<Object[]> ownerByCategory = transactionRepository
                .sumExpensesByCategoryOwnAccounts(s.owner().getId(), MARCH_START, MARCH_END);
        assertThat(ownerByCategory).hasSize(1);
        assertThat((BigDecimal) ownerByCategory.get(0)[3]).isEqualByComparingTo("200.00");

        List<Object[]> editorByCategory = transactionRepository
                .sumExpensesByCategoryOwnAccounts(s.editor().getId(), MARCH_START, MARCH_END);
        assertThat(editorByCategory).hasSize(1);
        assertThat(editorByCategory.get(0)[0]).isEqualTo(s.editorCategory().getId());
        assertThat((BigDecimal) editorByCategory.get(0)[3]).isEqualByComparingTo("70.00");
    }

    @Test
    @DisplayName("relatório da conta soma só aquela conta, de qualquer autor")
    void accountAggregations_sumOnlyThatAccount() {
        Scenario s = scenario();

        assertThat(transactionRepository.sumByAccountAndTypeAndPeriod(
                s.shared().getId(), TransactionType.EXPENSE, MARCH_START, APRIL_START))
                .isEqualByComparingTo("200.00");
        assertThat(transactionRepository.sumByAccountAndTypeAndPeriod(
                s.shared().getId(), TransactionType.INCOME, MARCH_START, APRIL_START))
                .isEqualByComparingTo("1000.00");

        List<Object[]> byCategory = transactionRepository
                .sumExpensesByCategoryInAccount(s.shared().getId(), MARCH_START, MARCH_END);
        assertThat(byCategory).hasSize(1);
        assertThat((BigDecimal) byCategory.get(0)[3]).isEqualByComparingTo("200.00");
    }

    @Test
    @DisplayName("evolução mensal pessoal e da conta seguem a mesma regra")
    void monthlyEvolution_personalAndAccount() {
        Scenario s = scenario();

        List<Object[]> ownerEvolution = transactionRepository
                .findMonthlyEvolutionOwnAccounts(s.owner().getId(), MARCH_START);
        assertThat(ownerEvolution).hasSize(1);
        assertThat((BigDecimal) ownerEvolution.get(0)[2]).isEqualByComparingTo("1000.00");
        assertThat((BigDecimal) ownerEvolution.get(0)[3]).isEqualByComparingTo("200.00");

        List<Object[]> editorEvolution = transactionRepository
                .findMonthlyEvolutionOwnAccounts(s.editor().getId(), MARCH_START);
        assertThat(editorEvolution).hasSize(1);
        assertThat((BigDecimal) editorEvolution.get(0)[2]).isEqualByComparingTo("0");
        assertThat((BigDecimal) editorEvolution.get(0)[3]).isEqualByComparingTo("70.00");

        List<Object[]> accountEvolution = transactionRepository
                .findMonthlyEvolutionInAccount(s.shared().getId(), MARCH_START);
        assertThat(accountEvolution).hasSize(1);
        assertThat((BigDecimal) accountEvolution.get(0)[2]).isEqualByComparingTo("1000.00");
        assertThat((BigDecimal) accountEvolution.get(0)[3]).isEqualByComparingTo("200.00");
    }

    @Test
    @DisplayName("gasto de orçamento: editor conta no da dona e conta conjunta não entra no do editor")
    void budgetSpending_countsEditorInOwnerBudgetOnly() {
        Scenario s = scenario();

        // Orçamento da dona na categoria dela: 150 + 50 do editor.
        List<Object[]> ownerSpent = transactionRepository.sumExpensesByCategoryIdsAndPeriod(
                s.owner().getId(), List.of(s.ownerCategory().getId()), MARCH_START, APRIL_START);
        assertThat(ownerSpent).hasSize(1);
        assertThat((BigDecimal) ownerSpent.get(0)[1]).isEqualByComparingTo("200.00");

        // Se o editor orçasse a mesma categoria (ex.: categoria
        // padrão), o gasto da conta conjunta não entraria no
        // orçamento pessoal dele: nenhuma linha volta.
        assertThat(transactionRepository.sumExpensesByCategoryIdsAndPeriod(
                s.editor().getId(), List.of(s.ownerCategory().getId()), MARCH_START, APRIL_START))
                .isEmpty();

        // O orçamento dele na categoria dele conta só a conta dele.
        List<Object[]> editorSpent = transactionRepository.sumExpensesByCategoryIdsAndPeriod(
                s.editor().getId(), List.of(s.editorCategory().getId()), MARCH_START, APRIL_START);
        assertThat(editorSpent).hasSize(1);
        assertThat((BigDecimal) editorSpent.get(0)[1]).isEqualByComparingTo("70.00");
    }

    @Test
    @DisplayName("duplicidade da importação é por conta: enxerga lançamento de qualquer autor")
    void importDuplicates_areByAccountRegardlessOfAuthor() {
        Scenario s = scenario();

        List<Object[]> existing = transactionRepository
                .findExistingForImport(s.shared().getId(), MARCH_START, MARCH_END);

        // As três linhas da conta conjunta, inclusive as do editor.
        assertThat(existing).hasSize(3);
        assertThat(existing).extracting(row -> (BigDecimal) row[1])
                .containsExactlyInAnyOrder(
                        new BigDecimal("150.00"), new BigDecimal("50.00"),
                        new BigDecimal("1000.00"));
    }

    @Test
    @DisplayName("alerta de recorrente busca regras das contas do dono, de qualquer autor")
    void recurringAlertRules_areByAccountOwner() {
        Scenario s = scenario();

        // Regra do editor na conta conjunta: alerta a dona.
        RecurringTransaction byEditorInShared = entityManager.persist(
                TestFixtures.recurring(s.editor(), s.shared(), s.ownerCategory()));
        // Regra da dona na conta do editor (cenário hipotético de
        // autoria cruzada): não alerta a dona, a conta não é dela.
        RecurringTransaction byOwnerInEditorAccount = entityManager.persist(
                TestFixtures.recurring(s.owner(), s.editorOwn(), s.editorCategory()));
        entityManager.flush();
        entityManager.clear();

        assertThat(recurringRepository.findActiveByAccountOwnerId(s.owner().getId()))
                .extracting(RecurringTransaction::getId)
                .containsExactly(byEditorInShared.getId());
        assertThat(recurringRepository.findActiveByAccountOwnerId(s.editor().getId()))
                .extracting(RecurringTransaction::getId)
                .containsExactly(byOwnerInEditorAccount.getId());
    }
}
