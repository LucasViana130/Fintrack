package com.projeto.fintrack.service;

import com.projeto.fintrack.domain.entity.Account;
import com.projeto.fintrack.domain.entity.Category;
import com.projeto.fintrack.domain.entity.Transaction;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.enums.AccountRole;
import com.projeto.fintrack.domain.enums.TransactionType;
import com.projeto.fintrack.domain.exception.BusinessException;
import com.projeto.fintrack.domain.exception.ResourceNotFoundException;
import com.projeto.fintrack.dto.request.InstallmentRequest;
import com.projeto.fintrack.dto.request.TransactionFilterRequest;
import com.projeto.fintrack.dto.request.TransactionRequest;
import com.projeto.fintrack.dto.response.PageResponse;
import com.projeto.fintrack.dto.response.TransactionResponse;
import com.projeto.fintrack.mapper.TransactionMapper;
import com.projeto.fintrack.observability.BusinessMetrics;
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
import java.util.Map;
import java.util.UUID;

/**
 * Transações, com a autorização do compartilhamento.
 *
 * <p>A regra que atravessa todos os métodos: visibilidade e escrita
 * são pela <b>conta</b>, não pelo autor do lançamento. Dono e editor
 * criam, editam e excluem qualquer lançamento da conta (inclusive um
 * do outro); leitor só lê; terceiro recebe 404, como se a transação
 * não existisse. Quem decide o papel é o {@link AccountAccessService}
 * — aqui só se traduz o "sem acesso" dele para o 404 da transação,
 * para a resposta não revelar nem a conta.
 *
 * <p>Categoria segue o livro-caixa da conta: numa conta
 * compartilhada, o editor lança com categoria padrão ou do dono da
 * conta, nunca com uma categoria própria dele. É o que mantém
 * relatório e orçamento do dono coerentes.
 */
@Service
@RequiredArgsConstructor
public class TransactionService {

    private final TransactionRepository transactionRepository;
    private final AccountAccessService accountAccessService;
    private final CategoryRepository categoryRepository;
    private final TransactionMapper transactionMapper;
    private final UserService userService;
    private final RecurringTransactionService recurringTransactionService;
    private final BudgetAlertService budgetAlertService;
    private final BusinessMetrics businessMetrics;

    @Transactional
    public TransactionResponse create(TransactionRequest request) {
        User user = userService.getAuthenticatedUser();

        AccountAccessService.AccountAccess access = requireWritableAccount(request.accountId(), user);
        Account account = access.account();
        Category category = getCategoryOfAccountBook(request.categoryId(), account);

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
        // O alerta é do dono da conta, não de quem lançou: quem
        // resolve isso é o affectedBy, a partir da conta.
        budgetAlertService.checkAfterExpenseChange(
                BudgetAlertService.affectedBy(List.of(saved)));
        return transactionMapper.toResponse(saved, access.role());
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
        // Papel da pessoa em cada conta visível, para cada linha do
        // extrato saber se oferece editar/excluir sem a tela cruzar
        // listas. Conta própria inativa não vem em listAccessible
        // (só ativas), mas as transações dela continuam visíveis
        // para o dono — daí o papel OWNER direto no mapa abaixo.
        Map<Long, AccountRole> roles = accountAccessService.rolesByAccountId(user);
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
        ).map(transaction -> transactionMapper.toResponse(transaction,
                roleIn(transaction.getAccount(), user, roles))));
    }

    @Transactional(readOnly = true)
    public TransactionResponse findById(Long id) {
        User user = userService.getAuthenticatedUser();
        Transaction transaction = getTransaction(id);
        AccountRole role = requireRoleIn(transaction, user, AccountRole.VIEWER);
        return transactionMapper.toResponse(transaction, role);
    }

    @Transactional
    public TransactionResponse update(Long id, TransactionRequest request) {
        User user = userService.getAuthenticatedUser();

        Transaction transaction = getTransaction(id);
        // Editar exige editor na conta onde o lançamento está hoje e,
        // se ele for movido, editor também na conta de destino: sem
        // isso, editor moveria lançamento do dono para a conta
        // privada dele e o extrato do dono perderia o registro.
        requireRoleIn(transaction, user, AccountRole.EDITOR);
        AccountAccessService.AccountAccess access = requireWritableAccount(request.accountId(), user);
        Account account = access.account();
        Category category = getCategoryOfAccountBook(request.categoryId(), account);

        validateCategoryType(request.type(), category);

        // Editar pode mover a despesa de categoria, de mês ou de
        // conta: os dois lados entram na checagem de alertas, o de
        // origem e o de destino, cada um com o dono da sua conta
        // (mover da conta conjunta para a pessoal avalia os dois
        // orçamentos). O lado de origem é capturado antes de mutar.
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
        budgetAlertService.checkAfterExpenseChange(affected);
        return transactionMapper.toResponse(saved, access.role());
    }

    @Transactional
    public void delete(Long id) {
        User user = userService.getAuthenticatedUser();
        Transaction transaction = getTransaction(id);
        requireRoleIn(transaction, user, AccountRole.EDITOR);
        List<BudgetAlertService.AffectedCategoryMonth> affected =
                BudgetAlertService.affectedBy(List.of(transaction));
        transactionRepository.delete(transaction);
        // Excluir não gera alerta novo por si só (o gasto cai), mas a
        // checagem roda igual: se a categoria já estava acima da
        // faixa sem aviso, o cruzamento é detectado aqui também.
        budgetAlertService.checkAfterExpenseChange(affected);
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

        AccountAccessService.AccountAccess access = requireWritableAccount(request.accountId(), user);
        Account account = access.account();
        Category category = getCategoryOfAccountBook(request.categoryId(), account);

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
                BudgetAlertService.affectedBy(saved));
        return saved.stream()
                .map(installment -> transactionMapper.toResponse(installment, access.role()))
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
                .findByInstallmentGroupIdOrderByInstallmentNumberAsc(groupId);
        if (installments.isEmpty()) {
            throw new ResourceNotFoundException("Parcelamento", groupId);
        }
        // Excluir o grupo exige editor em toda conta que ele toca
        // (normalmente uma só; uma parcela pode ter sido movida).
        // Terceiro recebe o mesmo 404 de grupo inexistente; leitor,
        // que enxerga as parcelas, recebe 403.
        try {
            installments.stream()
                    .map(Transaction::getAccount)
                    .map(Account::getId)
                    .distinct()
                    .forEach(accountId -> accountAccessService.requireAccess(
                            accountId, user, AccountRole.EDITOR));
        } catch (ResourceNotFoundException e) {
            throw new ResourceNotFoundException("Parcelamento", groupId);
        }
        List<BudgetAlertService.AffectedCategoryMonth> affected =
                BudgetAlertService.affectedBy(installments);
        transactionRepository.deleteAll(installments);
        budgetAlertService.checkAfterExpenseChange(affected);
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

    /**
     * Conta onde a pessoa pode lançar: dono ou editor, e ativa.
     * Terceiro recebe 404 (a conta não vaza), leitor recebe 403 e
     * conta própria inativa continua sendo o erro de negócio de
     * sempre — para convidado, conta desativada nem aparece (404 do
     * serviço de acesso), então o erro de inativa só alcança o dono.
     */
    private AccountAccessService.AccountAccess requireWritableAccount(Long accountId, User user) {
        AccountAccessService.AccountAccess access =
                accountAccessService.requireAccess(accountId, user, AccountRole.EDITOR);
        if (!Boolean.TRUE.equals(access.account().getActive())) {
            throw new BusinessException("A conta selecionada está inativa.");
        }
        return access;
    }

    private Transaction getTransaction(Long id) {
        return transactionRepository.findByIdWithDetails(id)
                .orElseThrow(() -> new ResourceNotFoundException("Transação", id));
    }

    /**
     * Papel da pessoa na conta da transação, exigindo o mínimo.
     * Sem acesso nenhum, o 404 é o da transação — responder "conta
     * não encontrada" revelaria que há uma conta por trás.
     */
    private AccountRole requireRoleIn(Transaction transaction, User user, AccountRole minRole) {
        try {
            return accountAccessService.requireAccess(
                    transaction.getAccount().getId(), user, minRole).role();
        } catch (ResourceNotFoundException e) {
            throw new ResourceNotFoundException("Transação", transaction.getId());
        }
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
     * Categoria do livro-caixa da conta: padrão do sistema ou do dono
     * da conta. Categoria própria do editor não entra numa conta
     * compartilhada — ela responderia 404 aqui, igual a categoria
     * inexistente, porque a busca é pelo dono da conta, não por quem
     * está lançando.
     */
    private Category getCategoryOfAccountBook(Long categoryId, Account account) {
        return categoryRepository.findAvailableByIdForUser(categoryId, account.getUser().getId())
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