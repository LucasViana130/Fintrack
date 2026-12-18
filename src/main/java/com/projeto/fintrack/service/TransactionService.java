package com.projeto.fintrack.service;

import com.projeto.fintrack.domain.entity.Account;
import com.projeto.fintrack.domain.entity.Category;
import com.projeto.fintrack.domain.entity.Transaction;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.exception.BusinessException;
import com.projeto.fintrack.domain.exception.ResourceNotFoundException;
import com.projeto.fintrack.domain.enums.TransactionType;
import com.projeto.fintrack.dto.request.InstallmentRequest;
import com.projeto.fintrack.dto.request.TransactionFilterRequest;
import com.projeto.fintrack.dto.request.TransactionRequest;
import com.projeto.fintrack.dto.response.PageResponse;
import com.projeto.fintrack.dto.response.TransactionResponse;
import com.projeto.fintrack.mapper.TransactionMapper;
import com.projeto.fintrack.observability.BusinessMetrics;
import com.projeto.fintrack.repository.AccountRepository;
import com.projeto.fintrack.repository.CategoryRepository;
import com.projeto.fintrack.repository.TransactionRepository;
import com.projeto.fintrack.repository.spec.TransactionSpec;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class TransactionService {

    private final TransactionRepository transactionRepository;
    private final AccountRepository accountRepository;
    private final CategoryRepository categoryRepository;
    private final TransactionMapper transactionMapper;
    private final UserService userService;
    private final RecurringTransactionService recurringTransactionService;
    private final BudgetAlertService budgetAlertService;
    private final BusinessMetrics businessMetrics;

    @Transactional
    public TransactionResponse create(TransactionRequest request) {
        User user = userService.getAuthenticatedUser();

        Account account = getActiveAccountOfUser(request.accountId(), user.getId());
        Category category = getActiveCategoryForUser(request.categoryId(), user.getId());

        validateCategoryType(request.type(), category);

        Transaction transaction = Transaction.builder()
                .createdBy(user)
                .account(account)
                .category(category)
                .type(request.type())
                .amount(request.amount())
                .description(request.description())
                .date(request.date())
                .build();

        Transaction saved = transactionRepository.save(transaction);
        businessMetrics.transactionCreated();
        // Checagem centralizada de alertas de orçamento: todo caminho
        // que mexe em despesa passa por ela (ver BudgetAlertService).
        budgetAlertService.checkAfterExpenseChange(
                user, BudgetAlertService.affectedBy(List.of(saved)));
        return transactionMapper.toResponse(saved);
    }

    // Não é readOnly de propósito: antes de listar, a geração
    // preguiçosa das recorrentes pode precisar gravar as ocorrências
    // que venceram desde a última visita (ver
    // RecurringTransactionService para o porquê de não haver
    // agendador).
    @Transactional
    public PageResponse<TransactionResponse> listWithFilters(TransactionFilterRequest filter) {
        User user = userService.getAuthenticatedUser();
        recurringTransactionService.generateDue(user);

        PageRequest pageable = PageRequest.of(
                filter.pageNumber(),
                filter.pageSize(),
                Sort.by(Sort.Direction.DESC, "date", "createdAt", "id")
        );

        // Devolve o envelope próprio da API, não o PageImpl do
        // Spring Data: o JSON dele é detalhe interno e instável
        // entre versões (ver PageResponse).
        return PageResponse.from(transactionRepository.findAll(
                TransactionSpec.filter(
                        user.getId(),
                        filter.startDate(),
                        filter.endDate(),
                        filter.type(),
                        filter.categoryId(),
                        filter.accountId()
                ),
                pageable
        ).map(transactionMapper::toResponse));
    }

    @Transactional(readOnly = true)
    public TransactionResponse findById(Long id) {
        User user = userService.getAuthenticatedUser();
        Transaction transaction = transactionRepository.findByIdAndCreatedById(id, user.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Transação", id));
        return transactionMapper.toResponse(transaction);
    }

    @Transactional
    public TransactionResponse update(Long id, TransactionRequest request) {
        User user = userService.getAuthenticatedUser();

        Transaction transaction = transactionRepository.findByIdAndCreatedById(id, user.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Transação", id));

        Account account = getActiveAccountOfUser(request.accountId(), user.getId());
        Category category = getActiveCategoryForUser(request.categoryId(), user.getId());

        validateCategoryType(request.type(), category);

        // Editar pode mover a despesa de categoria ou de mês: os dois
        // lados entram na checagem de alertas, o de origem e o de destino.
        List<BudgetAlertService.AffectedCategoryMonth> affected =
                new ArrayList<>(BudgetAlertService.affectedBy(List.of(transaction)));

        transaction.setAccount(account);
        transaction.setCategory(category);
        transaction.setType(request.type());
        transaction.setAmount(request.amount());
        transaction.setDescription(request.description());
        transaction.setDate(request.date());

        Transaction saved = transactionRepository.save(transaction);
        affected.addAll(BudgetAlertService.affectedBy(List.of(saved)));
        budgetAlertService.checkAfterExpenseChange(user, affected);
        return transactionMapper.toResponse(saved);
    }

    @Transactional
    public void delete(Long id) {
        User user = userService.getAuthenticatedUser();
        Transaction transaction = transactionRepository.findByIdAndCreatedById(id, user.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Transação", id));
        List<BudgetAlertService.AffectedCategoryMonth> affected =
                BudgetAlertService.affectedBy(List.of(transaction));
        transactionRepository.delete(transaction);
        // Excluir não gera alerta novo por si só (o gasto cai), mas a
        // checagem roda igual: se a categoria já estava acima da
        // faixa sem aviso, o cruzamento é detectado aqui também.
        budgetAlertService.checkAfterExpenseChange(user, affected);
    }

    /**
     * Cria uma compra parcelada: N transações mensais ligadas pelo
     * mesmo grupo.
     *
     * <p>Parcelas futuras são permitidas aqui (diferente da transação
     * comum, que não aceita data futura): é justamente o ponto do
     * parcelamento. Como cada parcela é uma transação normal, todas
     * já contam no saldo da conta desde a criação — comportamento de
     * limite de cartão, em que parcelar compromete o total na hora —
     * e cada uma entra nos relatórios no mês da própria data.
     */
    @Transactional
    public List<TransactionResponse> createInstallments(InstallmentRequest request) {
        User user = userService.getAuthenticatedUser();

        Account account = getActiveAccountOfUser(request.accountId(), user.getId());
        Category category = getActiveCategoryForUser(request.categoryId(), user.getId());

        validateCategoryType(request.type(), category);

        int total = request.installments();
        String groupId = UUID.randomUUID().toString();
        List<BigDecimal> amounts = splitAmount(request.totalAmount(), total);
        String baseDescription = request.description() == null ? "" : request.description().trim();

        List<Transaction> installments = new ArrayList<>(total);
        for (int i = 0; i < total; i++) {
            // A data de cada parcela sai sempre da data inicial + i
            // meses, nunca da parcela anterior: assim 31/01 gera
            // 28/02 e depois 31/03, sem "deriva" para o dia 28 nos
            // meses seguintes. O plusMonths do Java já ajusta para o
            // último dia quando o mês é mais curto.
            installments.add(Transaction.builder()
                    .createdBy(user)
                    .account(account)
                    .category(category)
                    .type(request.type())
                    .amount(amounts.get(i))
                    .description(installmentDescription(baseDescription, i + 1, total))
                    .date(request.firstDate().plusMonths(i))
                    .installmentGroupId(groupId)
                    .installmentNumber(i + 1)
                    .installmentTotal(total)
                    .build());
        }

        List<Transaction> saved = transactionRepository.saveAll(installments);
        // Uma checagem só para o parcelamento inteiro, com todos os
        // meses afetados: nada de um e-mail por parcela.
        budgetAlertService.checkAfterExpenseChange(
                user, BudgetAlertService.affectedBy(saved));
        return saved.stream()
                .map(transactionMapper::toResponse)
                .toList();
    }

    /**
     * Exclui o parcelamento inteiro (todas as parcelas do grupo).
     * Excluir uma parcela só continua sendo o {@link #delete(Long)}
     * comum, pelo id da transação.
     */
    @Transactional
    public void deleteInstallmentGroup(String groupId) {
        User user = userService.getAuthenticatedUser();
        List<Transaction> installments = transactionRepository
                .findByInstallmentGroupIdAndCreatedByIdOrderByInstallmentNumberAsc(groupId, user.getId());
        if (installments.isEmpty()) {
            // Grupo inexistente e grupo de outro usuário respondem
            // igual, para não revelar parcelamento alheio.
            throw new ResourceNotFoundException("Parcelamento", groupId);
        }
        List<BudgetAlertService.AffectedCategoryMonth> affected =
                BudgetAlertService.affectedBy(installments);
        transactionRepository.deleteAll(installments);
        budgetAlertService.checkAfterExpenseChange(user, affected);
    }

    /**
     * Divide o total entre as parcelas em centavos inteiros.
     *
     * <p>Dividir em BigDecimal direto geraria dízima (100 / 3) e a
     * soma das parcelas não fecharia com o total. Em centavos: cada
     * parcela recebe o piso da divisão e os centavos que sobram vão
     * um para cada uma das primeiras parcelas. Ex.: R$ 100 em 3 vira
     * 33,34 + 33,33 + 33,33, somando exatamente R$ 100.
     */
    private List<BigDecimal> splitAmount(BigDecimal totalAmount, int installments) {
        long totalCents = totalAmount.movePointRight(2).longValueExact();
        long baseCents = totalCents / installments;
        long remainderCents = totalCents % installments;

        List<BigDecimal> amounts = new ArrayList<>(installments);
        for (int i = 0; i < installments; i++) {
            long cents = baseCents + (i < remainderCents ? 1 : 0);
            amounts.add(BigDecimal.valueOf(cents, 2));
        }
        return amounts;
    }

    // "Notebook (2/10)"; sem descrição informada, só "(2/10)".
    private String installmentDescription(String baseDescription, int number, int total) {
        String suffix = "(" + number + "/" + total + ")";
        return baseDescription.isEmpty() ? suffix : baseDescription + " " + suffix;
    }

    private Account getActiveAccountOfUser(Long accountId, Long userId) {
        Account account = accountRepository.findByIdAndUserId(accountId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Conta", accountId));
        if (!account.getActive()) {
            throw new BusinessException("A conta selecionada está inativa.");
        }
        return account;
    }

    private Category getActiveCategoryForUser(Long categoryId, Long userId) {
        return categoryRepository.findAvailableByIdForUser(categoryId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Categoria", categoryId));
    }

    private void validateCategoryType(TransactionType type, Category category) {
        if (!category.getType().equals(type)) {
            throw new BusinessException(
                    "O tipo da transação (" + type + ") não é compatível com o tipo da categoria (" + category.getType() + ")."
            );
        }
    }
}