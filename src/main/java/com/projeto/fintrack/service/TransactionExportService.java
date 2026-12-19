package com.projeto.fintrack.service;

import com.projeto.fintrack.domain.entity.Transaction;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.enums.TransactionType;
import com.projeto.fintrack.domain.exception.BusinessException;
import com.projeto.fintrack.dto.request.TransactionFilterRequest;
import com.projeto.fintrack.repository.TransactionRepository;
import com.projeto.fintrack.repository.spec.TransactionSpec;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.text.NumberFormat;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Exportação das transações em CSV, no formato que uma pessoa abre
 * no Excel e que a própria importação de extrato consegue reler.
 *
 * <p>Escolhas de formato, todas pensando em quem usa planilha no
 * Brasil: separador {@code ;} (a vírgula é o decimal), valores em
 * pt-BR com sinal (despesa negativa, como no extrato do banco),
 * datas {@code dd/MM/yyyy} e BOM UTF-8 no começo para o Excel não
 * embaralhar os acentos. Como data, descrição e valor seguem o
 * mesmo formato da importação, o arquivo exportado pode ser
 * reimportado (as colunas extras — categoria, conta e tipo — são
 * ignoradas na volta; parcelas futuras viram erro de data futura,
 * como qualquer lançamento que ainda não aconteceu).
 *
 * <p>PDF ficou de fora de propósito: sem biblioteca nova ele sairia
 * malfeito, e o CSV bem feito serve tanto para planilha quanto para
 * backup e reimportação.
 */
@Service
@RequiredArgsConstructor
public class TransactionExportService {

    /**
     * Teto de linhas por exportação. Acima disso a resposta seria um
     * arquivo gigante gerado em memória; em vez de truncar em
     * silêncio (a pessoa acharia que exportou tudo), a API recusa e
     * pede para estreitar os filtros.
     */
    public static final int MAX_ROWS = 10_000;

    private static final String HEADER = "Data;Descrição;Categoria;Conta;Tipo;Valor";
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final Locale PT_BR = Locale.forLanguageTag("pt-BR");

    private final TransactionRepository transactionRepository;
    private final UserService userService;
    private final RecurringTransactionService recurringTransactionService;
    private final Clock clock;

    /** Arquivo pronto para download: nome sugerido e conteúdo. */
    public record ExportedCsv(String filename, byte[] content) {

        // Record com array: o equals/hashCode gerados comparariam o
        // array por referência, não pelo conteúdo. Sobrescrever com
        // Arrays.* faz dois arquivos iguais serem iguais de verdade.
        @Override
        public boolean equals(Object o) {
            return o instanceof ExportedCsv outro
                    && filename.equals(outro.filename)
                    && Arrays.equals(content, outro.content);
        }

        @Override
        public int hashCode() {
            return 31 * filename.hashCode() + Arrays.hashCode(content);
        }

        @Override
        public String toString() {
            return "ExportedCsv[filename=" + filename
                    + ", content=" + content.length + " bytes]";
        }
    }

    // Não é readOnly pelo mesmo motivo da listagem: a geração
    // preguiçosa das recorrentes pode gravar ocorrências vencidas
    // antes de exportar, para o arquivo não sair desatualizado.
    @Transactional
    public ExportedCsv export(TransactionFilterRequest filter) {
        User user = userService.getAuthenticatedUser();
        recurringTransactionService.generateDue(user);

        // Uma linha a mais que o teto: é assim que se descobre que
        // estourou sem contar a tabela inteira antes.
        PageRequest pageable = PageRequest.of(0, MAX_ROWS + 1,
                Sort.by(Sort.Direction.ASC, "date", "createdAt", "id"));

        // Os mesmos filtros e a mesma visibilidade da listagem:
        // o que a pessoa vê no extrato (contas próprias e
        // compartilhadas com ela), ela exporta. Conta ou categoria
        // sem acesso simplesmente não casa com nada e o arquivo sai
        // só com o cabeçalho, sem vazar se aquele id existe.
        List<Transaction> transactions = transactionRepository.findAll(
                TransactionSpec.filter(
                        user.getId(),
                        filter.startDate(),
                        filter.endDate(),
                        filter.type(),
                        filter.categoryId(),
                        filter.accountId()
                ),
                pageable
        ).getContent();

        if (transactions.size() > MAX_ROWS) {
            throw new BusinessException(
                    "A exportação passou de " + MAX_ROWS + " transações. "
                            + "Estreite o período ou os filtros e tente de novo.");
        }

        String filename = "fintrack-transacoes-" + LocalDate.now(clock) + ".csv";
        return new ExportedCsv(filename, toCsv(transactions));
    }

    private byte[] toCsv(List<Transaction> transactions) {
        StringBuilder csv = new StringBuilder();
        // BOM UTF-8: sem ele o Excel abre o arquivo como Latin-1 e
        // "Descrição" vira "DescriÃ§Ã£o".
        csv.append('\uFEFF');
        csv.append(HEADER).append("\r\n");
        for (Transaction transaction : transactions) {
            csv.append(DATE_FORMAT.format(transaction.getDate())).append(';')
                    .append(escape(transaction.getDescription())).append(';')
                    .append(escape(transaction.getCategory().getName())).append(';')
                    .append(escape(transaction.getAccount().getName())).append(';')
                    .append(transaction.getType() == TransactionType.INCOME ? "Receita" : "Despesa")
                    .append(';')
                    .append(formatAmount(transaction))
                    .append("\r\n");
        }
        return csv.toString().getBytes(StandardCharsets.UTF_8);
    }

    // Valor com sinal, como no extrato: despesa sai negativa. É o
    // sinal que a importação usa para decidir receita/despesa na
    // volta, por isso a coluna Tipo é só para leitura humana.
    private String formatAmount(Transaction transaction) {
        BigDecimal signed = transaction.getType() == TransactionType.EXPENSE
                ? transaction.getAmount().negate()
                : transaction.getAmount();
        NumberFormat format = NumberFormat.getNumberInstance(PT_BR);
        format.setMinimumFractionDigits(2);
        format.setMaximumFractionDigits(2);
        return format.format(signed);
    }

    // Campo com separador, aspas ou quebra de linha vai entre aspas,
    // com as aspas internas dobradas — a regra clássica do CSV, que
    // o parser da importação já sabe ler.
    private String escape(String field) {
        if (field == null) {
            return "";
        }
        if (field.contains(";") || field.contains("\"")
                || field.contains("\n") || field.contains("\r")) {
            return "\"" + field.replace("\"", "\"\"") + "\"";
        }
        return field;
    }
}
