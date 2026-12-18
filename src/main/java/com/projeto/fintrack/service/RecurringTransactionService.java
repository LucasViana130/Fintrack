package com.projeto.fintrack.service;

import com.projeto.fintrack.domain.entity.Account;
import com.projeto.fintrack.domain.entity.Category;
import com.projeto.fintrack.domain.entity.RecurringTransaction;
import com.projeto.fintrack.domain.entity.Transaction;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.exception.BusinessException;
import com.projeto.fintrack.domain.exception.ResourceNotFoundException;
import com.projeto.fintrack.dto.request.RecurringTransactionRequest;
import com.projeto.fintrack.dto.response.RecurringTransactionResponse;
import com.projeto.fintrack.repository.AccountRepository;
import com.projeto.fintrack.repository.CategoryRepository;
import com.projeto.fintrack.repository.RecurringTransactionRepository;
import com.projeto.fintrack.repository.TransactionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Regras e geração das transações recorrentes.
 *
 * <p><b>Por que não um agendador?</b> A API roda numa instância
 * gratuita que hiberna sem uso; um {@code @Scheduled} simplesmente
 * não dispararia enquanto o serviço dorme. A geração é, então,
 * <b>preguiçosa</b>: quando o usuário lista transações ou recorrentes,
 * {@link #generateDue(User)} gera todas as ocorrências vencidas até
 * hoje que ainda não existem. Como a consulta é justamente o momento
 * em que ele vai olhar os lançamentos, o efeito prático é o mesmo —
 * e se ele ficar meses sem entrar, o catch-up gera tudo de uma vez.
 *
 * <p><b>Idempotência:</b> cada ocorrência guarda o mês que representa
 * ({@code referenceMonth}); antes de gerar, consultamos os meses já
 * gerados e pulamos esses. Rodar a geração duas vezes seguidas não
 * duplica nada, e a UNIQUE(recurring_id, reference_month) no banco é
 * a rede de segurança final.
 */
@Service
@RequiredArgsConstructor
public class RecurringTransactionService {

    private final RecurringTransactionRepository recurringRepository;
    private final TransactionRepository transactionRepository;
    private final AccountRepository accountRepository;
    private final CategoryRepository categoryRepository;
    private final UserService userService;
    private final Clock clock;
    private final BudgetAlertService budgetAlertService;

    @Transactional
    public RecurringTransactionResponse create(RecurringTransactionRequest request) {
        User user = userService.getAuthenticatedUser();
        Account account = getAccountOfUser(request.accountId(), user.getId());
        Category category = getCategoryForUser(request.categoryId(), user.getId());
        validateCategoryType(request, category);

        RecurringTransaction recurring = RecurringTransaction.builder()
                .createdBy(user)
                .account(account)
                .category(category)
                .type(request.type())
                .amount(request.amount())
                .description(request.description())
                .dayOfMonth(request.dayOfMonth())
                .active(request.active() == null || request.active())
                .startMonth(request.startMonth() != null
                        ? request.startMonth()
                        : YearMonth.now(clock).toString())
                .build();

        RecurringTransaction saved = recurringRepository.save(recurring);

        // Já gera o que estiver vencido desde o mês inicial, para o
        // lançamento aparecer na hora em vez de só na próxima listagem.
        budgetAlertService.checkAfterExpenseChange(
                user, BudgetAlertService.affectedBy(generateDueFor(saved)));

        return toResponse(saved);
    }

    @Transactional
    public List<RecurringTransactionResponse> listAll() {
        User user = userService.getAuthenticatedUser();
        generateDue(user);
        return recurringRepository.findByCreatedByIdOrderByDayOfMonthAscIdAsc(user.getId())
                .stream()
                .map(this::toResponse)
                .toList();
    }

    /**
     * Editar a regra só afeta ocorrências futuras: transações já
     * geradas são histórico e não são reescritas. Se a edição
     * reativar uma regra pausada (ou mudar o dia), a geração roda em
     * seguida para colocar em dia o que venceu.
     */
    @Transactional
    public RecurringTransactionResponse update(Long id, RecurringTransactionRequest request) {
        User user = userService.getAuthenticatedUser();
        RecurringTransaction recurring = getOwned(id, user.getId());
        Account account = getAccountOfUser(request.accountId(), user.getId());
        Category category = getCategoryForUser(request.categoryId(), user.getId());
        validateCategoryType(request, category);

        recurring.setAccount(account);
        recurring.setCategory(category);
        recurring.setType(request.type());
        recurring.setAmount(request.amount());
        recurring.setDescription(request.description());
        recurring.setDayOfMonth(request.dayOfMonth());
        if (request.active() != null) {
            recurring.setActive(request.active());
        }
        if (request.startMonth() != null) {
            recurring.setStartMonth(request.startMonth());
        }

        RecurringTransaction saved = recurringRepository.save(recurring);
        budgetAlertService.checkAfterExpenseChange(
                user, BudgetAlertService.affectedBy(generateDueFor(saved)));
        return toResponse(saved);
    }

    /**
     * Excluir a regra não apaga as transações já geradas: o banco
     * zera o vínculo (ON DELETE SET NULL) e o histórico permanece.
     */
    @Transactional
    public void delete(Long id) {
        User user = userService.getAuthenticatedUser();
        recurringRepository.delete(getOwned(id, user.getId()));
    }

    /**
     * Gera as ocorrências vencidas de todas as regras ativas do
     * usuário. Chamado no início das listagens de transações e de
     * recorrentes — é o coração da geração preguiçosa.
     */
    @Transactional
    public void generateDue(User user) {
        // Gera tudo primeiro e checa alertas uma vez só no fim: o
        // catch-up de vários meses/regras não pode virar enxurrada.
        List<Transaction> generated = new ArrayList<>();
        for (RecurringTransaction recurring
                : recurringRepository.findByCreatedByIdAndActiveTrue(user.getId())) {
            generated.addAll(generateDueFor(recurring));
        }
        budgetAlertService.checkAfterExpenseChange(
                user, BudgetAlertService.affectedBy(generated));
    }

    /**
     * Gera, para uma regra, cada mês entre o início dela e o mês
     * corrente cuja data de ocorrência já chegou e que ainda não tem
     * transação. Meses futuros nunca são gerados antecipadamente.
     */
    private List<Transaction> generateDueFor(RecurringTransaction recurring) {
        if (!Boolean.TRUE.equals(recurring.getActive())) {
            return List.of();
        }
        List<Transaction> generated = new ArrayList<>();

        LocalDate today = LocalDate.now(clock);
        YearMonth currentMonth = YearMonth.from(today);
        YearMonth month = YearMonth.parse(recurring.getStartMonth());
        Set<String> alreadyGenerated = new HashSet<>(
                transactionRepository.findReferenceMonthsByRecurringId(recurring.getId()));

        while (!month.isAfter(currentMonth)) {
            String referenceMonth = month.toString();
            LocalDate occurrenceDate = occurrenceDate(month, recurring.getDayOfMonth());

            if (!occurrenceDate.isAfter(today) && !alreadyGenerated.contains(referenceMonth)) {
                generated.add(transactionRepository.save(Transaction.builder()
                        .createdBy(recurring.getCreatedBy())
                        .account(recurring.getAccount())
                        .category(recurring.getCategory())
                        .type(recurring.getType())
                        .amount(recurring.getAmount())
                        .description(recurring.getDescription())
                        .date(occurrenceDate)
                        .recurring(recurring)
                        .referenceMonth(referenceMonth)
                        .build()));
            }
            month = month.plusMonths(1);
        }
        return generated;
    }

    /** Dia 31 em fevereiro vira 28 (ou 29 em ano bissexto). */
    private LocalDate occurrenceDate(YearMonth month, int dayOfMonth) {
        return month.atDay(Math.min(dayOfMonth, month.lengthOfMonth()));
    }

    /**
     * Próxima data em que um lançamento será gerado. Se a ocorrência
     * deste mês ainda não venceu, é ela; senão, a do mês que vem.
     * Regra pausada não tem próxima ocorrência.
     */
    private LocalDate nextOccurrence(RecurringTransaction recurring) {
        if (!Boolean.TRUE.equals(recurring.getActive())) {
            return null;
        }
        LocalDate today = LocalDate.now(clock);
        YearMonth month = YearMonth.from(today);
        YearMonth start = YearMonth.parse(recurring.getStartMonth());
        if (month.isBefore(start)) {
            month = start;
        }
        LocalDate candidate = occurrenceDate(month, recurring.getDayOfMonth());
        if (candidate.isAfter(today)) {
            return candidate;
        }
        // A deste mês já venceu (e já foi gerada pela geração
        // preguiçosa); a próxima é a do mês seguinte.
        return occurrenceDate(month.plusMonths(1), recurring.getDayOfMonth());
    }

    private RecurringTransactionResponse toResponse(RecurringTransaction recurring) {
        return new RecurringTransactionResponse(
                recurring.getId(),
                recurring.getAccount().getId(),
                recurring.getAccount().getName(),
                recurring.getCategory().getId(),
                recurring.getCategory().getName(),
                recurring.getType(),
                recurring.getAmount(),
                recurring.getDescription(),
                recurring.getDayOfMonth(),
                recurring.getActive(),
                recurring.getStartMonth(),
                nextOccurrence(recurring)
        );
    }

    private RecurringTransaction getOwned(Long id, Long userId) {
        return recurringRepository.findByIdAndCreatedById(id, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Transação recorrente", id));
    }

    private Account getAccountOfUser(Long accountId, Long userId) {
        Account account = accountRepository.findByIdAndUserId(accountId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Conta", accountId));
        if (!account.getActive()) {
            throw new BusinessException("A conta selecionada está inativa.");
        }
        return account;
    }

    private Category getCategoryForUser(Long categoryId, Long userId) {
        return categoryRepository.findAvailableByIdForUser(categoryId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Categoria", categoryId));
    }

    private void validateCategoryType(RecurringTransactionRequest request, Category category) {
        if (!category.getType().equals(request.type())) {
            throw new BusinessException(
                    "O tipo da recorrente (" + request.type()
                            + ") não é compatível com o tipo da categoria (" + category.getType() + ").");
        }
    }
}
