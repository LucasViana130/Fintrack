package com.projeto.fintrack.support;

import com.projeto.fintrack.domain.entity.Account;
import com.projeto.fintrack.domain.entity.AccountShare;
import com.projeto.fintrack.domain.entity.AccountShareInvite;
import com.projeto.fintrack.domain.entity.Budget;
import com.projeto.fintrack.domain.entity.RecurringTransaction;
import com.projeto.fintrack.domain.entity.SavingsGoal;
import com.projeto.fintrack.domain.entity.Category;
import com.projeto.fintrack.domain.entity.Transaction;
import com.projeto.fintrack.domain.entity.Transfer;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.enums.AccountType;
import com.projeto.fintrack.domain.enums.ShareRole;
import com.projeto.fintrack.domain.enums.TransactionType;
import com.projeto.fintrack.dto.request.AccountRequest;
import com.projeto.fintrack.dto.request.BudgetRequest;
import com.projeto.fintrack.dto.request.RecurringTransactionRequest;
import com.projeto.fintrack.dto.request.SavingsGoalRequest;
import com.projeto.fintrack.dto.request.CategoryRequest;
import com.projeto.fintrack.dto.request.InstallmentRequest;
import com.projeto.fintrack.dto.request.TransactionRequest;
import com.projeto.fintrack.dto.request.TransferRequest;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Fábrica de objetos de teste com valores padrão válidos.
 *
 * <p>A ideia é cada teste declarar só o que importa para o cenário dele
 * ("uma conta inativa", "uma categoria de receita") e deixar o resto com
 * um padrão sensato, em vez de repetir builders gigantes em todo teste.
 * Quando um teste precisa de um valor diferente, ele ajusta o objeto
 * retornado com os setters da entidade.
 *
 * <p>O e-mail de cada usuário é único (UUID) porque os testes de
 * integração compartilham o mesmo banco e rodam em qualquer ordem:
 * e-mails repetidos colidiriam na constraint de unicidade.
 */
public final class TestFixtures {

    /** Data fixa usada nos padrões — teste nunca depende do dia de hoje. */
    public static final LocalDate DEFAULT_DATE = LocalDate.of(2026, 3, 10);

    private TestFixtures() {
        // Classe utilitária: só métodos estáticos, nunca instanciada.
    }

    /** E-mail único por chamada, para testes que compartilham o banco. */
    public static String uniqueEmail() {
        return "usuario-" + UUID.randomUUID() + "@teste.example.com";
    }

    /** Usuário válido ainda não persistido (sem id). */
    public static User user() {
        return User.builder()
                .name("Usuária de Teste")
                .email(uniqueEmail())
                .password("senha-codificada-de-teste")
                .build();
    }

    /** Usuário válido com id definido, como se já estivesse no banco. */
    public static User user(Long id) {
        User user = user();
        user.setId(id);
        return user;
    }

    /** Conta corrente ativa do usuário, ainda não persistida. */
    public static Account account(User user) {
        return Account.builder()
                .user(user)
                .name("Conta Corrente")
                .type(AccountType.CHECKING)
                .description("Conta principal")
                .active(true)
                .build();
    }

    /** Conta válida com id definido, como se já estivesse no banco. */
    public static Account account(Long id, User user) {
        Account account = account(user);
        account.setId(id);
        return account;
    }

    /** Categoria de despesa ativa do usuário, ainda não persistida. */
    public static Category category(User user) {
        return Category.builder()
                .user(user)
                .name("Alimentação")
                .type(TransactionType.EXPENSE)
                .color("#F44336")
                .active(true)
                .build();
    }

    /** Categoria válida com id definido, como se já estivesse no banco. */
    public static Category category(Long id, User user) {
        Category category = category(user);
        category.setId(id);
        return category;
    }

    /**
     * Categoria padrão do sistema: é a que tem {@code user == null}
     * (criada pela migration V5 e visível para todos os usuários).
     */
    public static Category defaultCategory(Long id) {
        Category category = category(null);
        category.setId(id);
        return category;
    }

    /** Transação de despesa válida ligando usuário, conta e categoria. */
    public static Transaction transaction(User user, Account account, Category category) {
        return Transaction.builder()
                .createdBy(user)
                .account(account)
                .category(category)
                .type(TransactionType.EXPENSE)
                .amount(new BigDecimal("150.00"))
                .description("Mercado")
                .date(DEFAULT_DATE)
                .build();
    }

    /** Transferência válida entre as duas contas dadas. */
    public static Transfer transfer(User user, Account from, Account to) {
        return Transfer.builder()
                .createdBy(user)
                .fromAccount(from)
                .toAccount(to)
                .amount(new BigDecimal("200.00"))
                .description("Reserva do mês")
                .date(DEFAULT_DATE)
                .build();
    }

    /** Requisição válida para transferir entre as contas dadas. */
    public static TransferRequest transferRequest(Long fromAccountId, Long toAccountId) {
        return new TransferRequest(fromAccountId, toAccountId,
                new BigDecimal("200.00"), "Reserva do mês", DEFAULT_DATE);
    }

    /** Orçamento válido de R$ 800/mês para a categoria dada. */
    public static Budget budget(User user, Category category) {
        return Budget.builder()
                .user(user)
                .category(category)
                .monthlyLimit(new BigDecimal("800.00"))
                .build();
    }

    /** Requisição válida para orçar a categoria dada. */
    public static BudgetRequest budgetRequest(Long categoryId) {
        return new BudgetRequest(categoryId, new BigDecimal("800.00"));
    }

    /** Recorrente de despesa válida: R$ 100 todo dia 10, desde março/2026. */
    public static RecurringTransaction recurring(User user, Account account, Category category) {
        return RecurringTransaction.builder()
                .createdBy(user)
                .account(account)
                .category(category)
                .type(TransactionType.EXPENSE)
                .amount(new BigDecimal("100.00"))
                .description("Assinatura")
                .dayOfMonth(10)
                .active(true)
                .startMonth("2026-03")
                .build();
    }

    /** Requisição válida para criar a recorrente padrão acima. */
    public static RecurringTransactionRequest recurringRequest(Long accountId, Long categoryId) {
        return new RecurringTransactionRequest(accountId, categoryId, TransactionType.EXPENSE,
                new BigDecimal("100.00"), "Assinatura", 10, null, null);
    }

    /** Meta de economia válida: R$ 80 mil de alvo, R$ 60 mil guardados, sem prazo. */
    public static SavingsGoal savingsGoal(User user) {
        return SavingsGoal.builder()
                .user(user)
                .name("Entrada da casa")
                .targetAmount(new BigDecimal("80000.00"))
                .currentAmount(new BigDecimal("60000.00"))
                .build();
    }

    /** Requisição válida para criar a meta padrão acima. */
    public static SavingsGoalRequest savingsGoalRequest() {
        return new SavingsGoalRequest("Entrada da casa",
                new BigDecimal("80000.00"), new BigDecimal("60000.00"), null);
    }

    /** Acesso de convidado à conta, no papel dado, ainda não persistido. */
    public static AccountShare accountShare(Account account, User guest, ShareRole role) {
        return AccountShare.builder()
                .account(account)
                .user(guest)
                .role(role)
                .build();
    }

    /** Convite pendente válido para o e-mail dado, ainda não persistido. */
    public static AccountShareInvite accountShareInvite(
            Account account, User invitedBy, String invitedEmail, ShareRole role) {
        return AccountShareInvite.builder()
                .account(account)
                .invitedEmail(invitedEmail)
                .role(role)
                .tokenHash("a".repeat(64))
                .expiresAt(LocalDateTime.of(2026, 3, 17, 12, 0))
                .invitedBy(invitedBy)
                .build();
    }

    /** Requisição válida para criar uma conta. */
    public static AccountRequest accountRequest() {
        return new AccountRequest("Conta Corrente", AccountType.CHECKING, "Conta principal");
    }

    /** Requisição válida para criar uma categoria de despesa. */
    public static CategoryRequest categoryRequest() {
        return new CategoryRequest("Alimentação", TransactionType.EXPENSE, "#F44336");
    }

    /** Requisição válida de parcelamento: R$ 300 em 3x a partir da data padrão. */
    public static InstallmentRequest installmentRequest(Long accountId, Long categoryId) {
        return new InstallmentRequest(accountId, categoryId, TransactionType.EXPENSE,
                new BigDecimal("300.00"), 3, "Notebook", DEFAULT_DATE);
    }

    /** Requisição válida para criar uma despesa na conta/categoria dadas. */
    public static TransactionRequest expenseRequest(Long accountId, Long categoryId) {
        return new TransactionRequest(accountId, categoryId, TransactionType.EXPENSE,
                new BigDecimal("150.00"), "Mercado", DEFAULT_DATE);
    }
}
