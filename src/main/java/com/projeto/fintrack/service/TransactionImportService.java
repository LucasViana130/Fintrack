package com.projeto.fintrack.service;

import com.projeto.fintrack.domain.entity.Account;
import com.projeto.fintrack.domain.entity.Category;
import com.projeto.fintrack.domain.entity.Transaction;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.enums.AccountRole;
import com.projeto.fintrack.domain.enums.ImportRowStatus;
import com.projeto.fintrack.domain.enums.TransactionType;
import com.projeto.fintrack.domain.exception.BusinessException;
import com.projeto.fintrack.domain.exception.ResourceNotFoundException;
import com.projeto.fintrack.dto.request.ImportTransactionsRequest;
import com.projeto.fintrack.dto.response.ImportPreviewResponse;
import com.projeto.fintrack.dto.response.ImportResultResponse;
import com.projeto.fintrack.repository.CategoryRepository;
import com.projeto.fintrack.repository.TransactionRepository;
import com.projeto.fintrack.service.CsvStatementParser.ParsedRow;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Importação de extrato em CSV em duas etapas, sem guardar estado no
 * servidor entre elas.
 *
 * <p>Na prévia, o arquivo é interpretado e cada linha volta com sua
 * situação (pronta, duplicada ou com erro), para a pessoa revisar e
 * escolher a categoria de cada uma. Na confirmação, a tela devolve
 * as linhas marcadas e tudo é gravado numa transação de banco só:
 * ou entram todas, ou nenhuma.
 *
 * <p><b>Conta compartilhada:</b> importar é escrever, então exige
 * editor na conta (leitor recebe 403, terceiro 404). A categoria de
 * cada linha segue o livro-caixa da conta — padrão ou do dono dela,
 * nunca categoria própria do editor — e a duplicidade é por conta,
 * sem olhar o autor: linha que o dono já lançou aparece como
 * duplicada para o editor importar o mesmo extrato. O alerta de
 * orçamento do lote vai para o dono da conta.
 */
@Service
@RequiredArgsConstructor
public class TransactionImportService {

    /** Teto do arquivo: extrato de 1000 linhas cabe folgado em 1 MB. */
    static final long MAX_FILE_SIZE_BYTES = 1024L * 1024L;

    private final TransactionRepository transactionRepository;
    private final AccountAccessService accountAccessService;
    private final CategoryRepository categoryRepository;
    private final UserService userService;
    private final CsvStatementParser parser;
    private final Clock clock;
    private final BudgetAlertService budgetAlertService;

    /**
     * Interpreta o arquivo e marca duplicadas, sem gravar nada.
     * Duplicada é a linha que já existe na mesma conta com mesma
     * data, valor, tipo e descrição — ou que se repete dentro do
     * próprio arquivo, caso em que só a primeira entra como pronta.
     */
    @Transactional(readOnly = true)
    public ImportPreviewResponse preview(MultipartFile file, Long accountId) {
        User user = userService.getAuthenticatedUser();
        Account account = requireWritableAccount(accountId, user);

        if (file == null || file.isEmpty()) {
            throw new BusinessException("Selecione o arquivo CSV do extrato.");
        }
        if (file.getSize() > MAX_FILE_SIZE_BYTES) {
            throw new BusinessException(
                    "O arquivo passa de 1 MB. Exporte um período menor do extrato e tente de novo.");
        }

        List<ParsedRow> parsed = parser.parse(readBytes(file), LocalDate.now(clock));
        Set<String> existing = existingKeys(account.getId(), parsed);
        Set<String> seenInFile = new HashSet<>();

        List<ImportPreviewResponse.ImportPreviewRowResponse> rows = new ArrayList<>(parsed.size());
        int ok = 0;
        int duplicates = 0;
        int errors = 0;
        for (ParsedRow row : parsed) {
            if (!row.isValid()) {
                errors++;
                rows.add(toResponse(row, ImportRowStatus.ERROR, row.error()));
                continue;
            }
            String key = duplicateKey(row.date(), row.amount(), row.type(), row.description());
            if (existing.contains(key)) {
                duplicates++;
                rows.add(toResponse(row, ImportRowStatus.DUPLICATE,
                        "Já existe um lançamento igual nesta conta."));
            } else if (!seenInFile.add(key)) {
                duplicates++;
                rows.add(toResponse(row, ImportRowStatus.DUPLICATE,
                        "Linha repetida dentro do arquivo."));
            } else {
                ok++;
                rows.add(toResponse(row, ImportRowStatus.OK, null));
            }
        }

        return new ImportPreviewResponse(rows,
                new ImportPreviewResponse.Summary(rows.size(), ok, duplicates, errors));
    }

    /**
     * Grava as linhas confirmadas, tudo ou nada.
     *
     * <p>A duplicidade não é revalidada aqui de propósito: quem
     * confirmou viu a prévia com as duplicadas desmarcadas, e se
     * marcou uma mesmo assim, é porque quer o lançamento. Conta,
     * categoria e tipo, sim, são validados como na criação comum —
     * a tela não é fonte confiável.
     */
    @Transactional
    public ImportResultResponse importRows(ImportTransactionsRequest request) {
        User user = userService.getAuthenticatedUser();
        Account account = requireWritableAccount(request.accountId(), user);

        if (request.rows() == null || request.rows().isEmpty()) {
            throw new BusinessException("Nenhuma linha selecionada para importar.");
        }
        if (request.rows().size() > CsvStatementParser.MAX_ROWS) {
            throw new BusinessException(
                    "Importe no máximo " + CsvStatementParser.MAX_ROWS + " linhas por vez.");
        }

        // Resolve e valida tudo antes de montar qualquer transação:
        // se uma linha estiver errada, nada é salvo.
        Map<Long, Category> categories = new HashMap<>();
        List<Transaction> transactions = new ArrayList<>(request.rows().size());
        for (ImportTransactionsRequest.ImportRowRequest row : request.rows()) {
            // Categoria do livro-caixa da conta (padrão ou do dono
            // dela): categoria própria do editor responde 404 aqui,
            // igual a categoria inexistente.
            Category category = categories.computeIfAbsent(row.categoryId(),
                    id -> categoryRepository.findAvailableByIdForUser(
                                    id, account.getUser().getId())
                            .orElseThrow(() -> new ResourceNotFoundException("Categoria", id)));
            if (!category.getType().equals(row.type())) {
                throw new BusinessException(
                        "O tipo da transação (" + row.type() + ") não é compatível com o tipo da categoria ("
                                + category.getType() + "). Nenhuma linha foi importada.");
            }
            transactions.add(Transaction.builder()
                    .createdBy(user)
                    .account(account)
                    .category(category)
                    .type(row.type())
                    .amount(row.amount())
                    .description(normalizeDescription(row.description()))
                    .date(row.date())
                    .build());
        }

        transactionRepository.saveAll(transactions);
        // Checagem única depois do lote inteiro: importar 500 linhas
        // que estouram um orçamento gera um alerta consolidado por
        // categoria, não um e-mail por linha importada.
        budgetAlertService.checkAfterExpenseChange(
                BudgetAlertService.affectedBy(transactions));
        return new ImportResultResponse(transactions.size());
    }

    private byte[] readBytes(MultipartFile file) {
        try {
            return file.getBytes();
        } catch (IOException e) {
            throw new BusinessException("Não foi possível ler o arquivo enviado. Tente de novo.");
        }
    }

    // Busca de uma vez os lançamentos existentes no período coberto
    // pelo arquivo, em vez de consultar linha a linha.
    private Set<String> existingKeys(Long accountId, List<ParsedRow> parsed) {
        List<LocalDate> dates = parsed.stream()
                .filter(ParsedRow::isValid)
                .map(ParsedRow::date)
                .toList();
        if (dates.isEmpty()) {
            return Set.of();
        }
        LocalDate start = dates.stream().min(LocalDate::compareTo).orElseThrow();
        LocalDate end = dates.stream().max(LocalDate::compareTo).orElseThrow();

        Set<String> keys = new HashSet<>();
        for (Object[] existing : transactionRepository.findExistingForImport(accountId, start, end)) {
            keys.add(duplicateKey(
                    (LocalDate) existing[0],
                    (BigDecimal) existing[1],
                    (TransactionType) existing[2],
                    (String) existing[3]));
        }
        return keys;
    }

    // Identidade de uma linha para fins de duplicidade: mesma data,
    // valor, tipo e descrição (comparação exata, só com trim).
    private String duplicateKey(LocalDate date, BigDecimal amount, TransactionType type, String description) {
        return date + "|" + amount.setScale(2).toPlainString() + "|" + type + "|"
                + (description == null ? "" : description.trim());
    }

    private String normalizeDescription(String description) {
        if (description == null || description.isBlank()) {
            return null;
        }
        return description.trim();
    }

    private ImportPreviewResponse.ImportPreviewRowResponse toResponse(
            ParsedRow row, ImportRowStatus status, String message) {
        return new ImportPreviewResponse.ImportPreviewRowResponse(
                row.line(), row.date(), row.description(), row.amount(), row.type(), status, message);
    }

    /**
     * Conta onde a pessoa pode importar: dono ou editor, e ativa.
     * Terceiro recebe 404 (a conta não vaza), leitor recebe 403 e
     * conta própria inativa continua sendo o erro de negócio de
     * sempre — para convidado, conta desativada nem aparece (404 do
     * serviço de acesso), então o erro de inativa só alcança o dono.
     */
    private Account requireWritableAccount(Long accountId, User user) {
        Account account = accountAccessService
                .requireAccess(accountId, user, AccountRole.EDITOR).account();
        if (!Boolean.TRUE.equals(account.getActive())) {
            throw new BusinessException("A conta selecionada está inativa.");
        }
        return account;
    }
}
