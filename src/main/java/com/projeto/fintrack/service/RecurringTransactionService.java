package com.projeto.fintrack.service;

import com.projeto.fintrack.domain.entity.Account;
import com.projeto.fintrack.domain.entity.Category;
import com.projeto.fintrack.domain.entity.RecurringTransaction;
import com.projeto.fintrack.domain.entity.Transaction;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.enums.AccountRole;
import com.projeto.fintrack.domain.exception.BusinessException;
import com.projeto.fintrack.domain.exception.ForbiddenException;
import com.projeto.fintrack.domain.exception.ResourceNotFoundException;
import com.projeto.fintrack.dto.request.RecurringTransactionRequest;
import com.projeto.fintrack.dto.response.RecurringTransactionResponse;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
 *
 * <p><b>Compartilhamento:</b> visibilidade e escrita são pela conta
 * da regra, não pelo autor dela — leitor vê as regras, editor cria,
 * edita, pausa e exclui (inclusive regra do dono), terceiro recebe
 * 404. A geração preguiçosa segue o mesmo princípio: é por
 * <b>acesso à conta</b>, não por autor da regra, então a visita do
 * editor ou do leitor materializa as ocorrências vencidas da conta
 * conjunta. Gerar ocorrência é manter o extrato em dia, não é
 * escrita de quem visita: a ocorrência nasce com autor = autor da
 * regra. A categoria segue o livro-caixa da conta (padrão ou do dono
 * da conta), como na transação comum.
 */
@Service
@RequiredArgsConstructor
public class RecurringTransactionService {

    private final RecurringTransactionRepository recurringRepository;
    private final TransactionRepository transactionRepository;
    private final AccountAccessService accountAccessService;
    private final CategoryRepository categoryRepository;
    private final UserService userService;
    private final Clock clock;
    private final BudgetAlertService budgetAlertService;

    @Transactional
    public RecurringTransactionResponse create(RecurringTransactionRequest request) {
        User user = userService.getAuthenticatedUser();
        AccountAccessService.AccountAccess access =
                requireWritableAccount(request.accountId(), user);
        Account account = access.account();
        Category category = getCategoryOfAccountBook(request.categoryId(), account);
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
        checkBudgetAlerts(account.getUser(), generateDueFor(saved));

        return toResponse(saved, access.role());
    }

    @Transactional
    public List<RecurringTransactionResponse> listAll() {
        User user = userService.getAuthenticatedUser();
        generateDue(user);
        // Papel da pessoa em cada conta visível, para cada regra saber
        // se a tela oferece editar/pausar/excluir sem cruzar listas.
        Map<Long, AccountRole> roles = accountAccessService.rolesByAccountId(user);
        return recurringRepository.findVisibleToUser(user.getId())
                .stream()
                .map(recurring -> toResponse(recurring,
                        roleIn(recurring.getAccount(), user, roles)))
                .toList();
    }

    /**
     * Editar a regra só afeta ocorrências futuras: transações já
     * geradas são histórico e não são reescritas. Se a edição
     * reativar uma regra pausada (ou mudar o dia), a geração roda em
     * seguida para colocar em dia o que venceu.
     *
     * <p>Repontar a regra para outra conta exige editor na conta de
     * hoje e na de destino, igual a mover um lançamento: sem isso, o
     * editor tiraria a regra da conta conjunta (ou plantaria uma nela
     * vindo da conta privada dele) sem o dono perceber.
     */
    @Transactional
    public RecurringTransactionResponse update(Long id, RecurringTransactionRequest request) {
        User user = userService.getAuthenticatedUser();
        RecurringTransaction recurring = getRecurring(id);
        requireRoleIn(recurring, user, AccountRole.EDITOR);
        AccountAccessService.AccountAccess access =
                requireWritableAccount(request.accountId(), user);
        Account account = access.account();
        Category category = getCategoryOfAccountBook(request.categoryId(), account);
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
        checkBudgetAlerts(account.getUser(), generateDueFor(saved));
        return toResponse(saved, access.role());
    }

    /**
     * Excluir a regra não apaga as transações já geradas: o banco
     * zera o vínculo (ON DELETE SET NULL) e o histórico permanece.
     */
    @Transactional
    public void delete(Long id) {
        User user = userService.getAuthenticatedUser();
        RecurringTransaction recurring = getRecurring(id);
        requireRoleIn(recurring, user, AccountRole.EDITOR);
        recurringRepository.delete(recurring);
    }

    /**
     * Gera as ocorrências vencidas das regras ativas das contas que a
     * pessoa enxerga — próprias ou compartilhadas com ela, de
     * qualquer autor. Chamado no início das listagens de transações
     * e de recorrentes e da exportação: é o coração da geração
     * preguiçosa.
     *
     * <p>Quem visita pode ser só leitor da conta: mesmo assim a
     * geração roda, porque ela não é uma escrita do leitor, é o
     * extrato se colocando em dia. A ocorrência nasce com autor =
     * autor da regra, não com quem disparou a visita.
     */
    @Transactional
    public void generateDue(User user) {
        // Gera tudo primeiro e checa alertas uma vez só por dono de
        // conta no fim: o catch-up de vários meses/regras não pode
        // virar enxurrada, e o alerta de orçamento é do dono da conta
        // onde a despesa caiu — não de quem visitou a tela, que pode
        // ser um convidado sem orçamento nenhum naquela categoria.
        Map<Long, User> ownersById = new LinkedHashMap<>();
        Map<Long, List<Transaction>> generatedByOwnerId = new LinkedHashMap<>();
        for (RecurringTransaction recurring
                : recurringRepository.findActiveVisibleToUser(user.getId())) {
            List<Transaction> generated = generateDueFor(recurring);
            if (!generated.isEmpty()) {
                User owner = recurring.getAccount().getUser();
                ownersById.putIfAbsent(owner.getId(), owner);
                generatedByOwnerId
                        .computeIfAbsent(owner.getId(), id -> new ArrayList<>())
                        .addAll(generated);
            }
        }
        generatedByOwnerId.forEach((ownerId, generated) ->
                checkBudgetAlerts(ownersById.get(ownerId), generated));
    }

    /**
     * Desativa as regras ativas que um convidado criou numa conta.
     *
     * <p>É a regra de limpeza da revogação (a revogação em si chega
     * na fatia dos convites): quando o acesso do convidado cai, as
     * regras dele naquela conta precisam parar de gerar lançamento no
     * extrato do dono para sempre. As transações já geradas ficam,
     * com a autoria preservada — são histórico, não do convidado.
     * Regras do dono e de outros convidados não são tocadas.
     *
     * @return quantas regras foram desativadas
     */
    @Transactional
    public int deactivateRulesCreatedByGuest(Long accountId, Long guestUserId) {
        return recurringRepository.deactivateByAccountIdAndCreatedById(accountId, guestUserId);
    }

    private void checkBudgetAlerts(User accountOwner, List<Transaction> generated) {
        budgetAlertService.checkAfterExpenseChange(
                accountOwner, BudgetAlertService.affectedBy(generated));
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

    private RecurringTransactionResponse toResponse(
            RecurringTransaction recurring, AccountRole accountRole) {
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
                nextOccurrence(recurring),
                recurring.getCreatedBy().getName(),
                accountRole
        );
    }

    private RecurringTransaction getRecurring(Long id) {
        return recurringRepository.findByIdWithDetails(id)
                .orElseThrow(() -> new ResourceNotFoundException("Transação recorrente", id));
    }

    /**
     * Papel da pessoa na conta da regra, exigindo o mínimo. Sem
     * acesso nenhum, o 404 é o da regra — responder "conta não
     * encontrada" revelaria que há uma conta por trás. Com acesso
     * insuficiente (leitor tentando escrever), 403.
     */
    private AccountRole requireRoleIn(
            RecurringTransaction recurring, User user, AccountRole minRole) {
        AccountRole role = accountAccessService.roleIn(recurring.getAccount(), user);
        if (role == null) {
            throw new ResourceNotFoundException("Transação recorrente", recurring.getId());
        }
        if (!role.atLeast(minRole)) {
            throw new ForbiddenException(
                    "Você não tem permissão para realizar esta ação nesta conta.");
        }
        return role;
    }

    // Papel na conta para a listagem: mapa das contas acessíveis
    // ativas, com dono resolvido direto (cobre a conta própria
    // inativa, que não está no mapa).
    private AccountRole roleIn(Account account, User user, Map<Long, AccountRole> roles) {
        if (account.getUser().getId().equals(user.getId())) {
            return AccountRole.OWNER;
        }
        return roles.get(account.getId());
    }

    /**
     * Conta onde a pessoa pode criar/editar regra: dono ou editor, e
     * ativa. Terceiro recebe 404, leitor 403, e o erro de conta
     * inativa só alcança o dono (para convidado, conta desativada
     * nem aparece).
     */
    private AccountAccessService.AccountAccess requireWritableAccount(Long accountId, User user) {
        AccountAccessService.AccountAccess access =
                accountAccessService.requireAccess(accountId, user, AccountRole.EDITOR);
        if (!Boolean.TRUE.equals(access.account().getActive())) {
            throw new BusinessException("A conta selecionada está inativa.");
        }
        return access;
    }

    /**
     * Categoria do livro-caixa da conta: padrão do sistema ou do dono
     * da conta. Categoria própria do editor não entra numa conta
     * compartilhada — ela responderia 404 aqui, igual a categoria
     * inexistente, porque a busca é pelo dono da conta, não por quem
     * está criando a regra.
     */
    private Category getCategoryOfAccountBook(Long categoryId, Account account) {
        return categoryRepository.findAvailableByIdForUser(categoryId, account.getUser().getId())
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
