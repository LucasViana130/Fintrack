package com.projeto.fintrack.service;

import com.projeto.fintrack.domain.entity.Account;
import com.projeto.fintrack.domain.entity.Category;
import com.projeto.fintrack.domain.entity.Transaction;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.enums.TransactionType;
import com.projeto.fintrack.domain.exception.BusinessException;
import com.projeto.fintrack.dto.request.TransactionFilterRequest;
import com.projeto.fintrack.repository.TransactionRepository;
import com.projeto.fintrack.support.TestFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;

/**
 * Testes da exportação em CSV: formato pt-BR com sinal, escape de
 * campos, teto de linhas e a ida e volta com a importação — o
 * arquivo exportado precisa ser relido pelo parser do extrato.
 */
@ExtendWith(MockitoExtension.class)
class TransactionExportServiceTest {

    @Mock
    private TransactionRepository transactionRepository;
    @Mock
    private UserService userService;
    @Mock
    private RecurringTransactionService recurringTransactionService;

    private TransactionExportService service;
    private User user;
    private Account account;
    private Category category;

    @BeforeEach
    void setUp() {
        // Relógio fixo: o nome do arquivo carrega a data de hoje.
        Clock clock = Clock.fixed(
                Instant.parse("2026-03-15T12:00:00Z"), ZoneId.of("America/Sao_Paulo"));
        service = new TransactionExportService(
                transactionRepository, userService, recurringTransactionService, clock);
        user = TestFixtures.user(1L);
        account = TestFixtures.account(10L, user);
        category = TestFixtures.category(20L, user);
        lenient().when(userService.getAuthenticatedUser()).thenReturn(user);
    }

    private Transaction transaction(TransactionType type, String amount,
                                    String description, LocalDate date) {
        Transaction transaction = TestFixtures.transaction(user, account, category);
        transaction.setType(type);
        transaction.setAmount(new BigDecimal(amount));
        transaction.setDescription(description);
        transaction.setDate(date);
        return transaction;
    }

    private void givenTransactions(List<Transaction> transactions) {
        given(transactionRepository.findAll(
                any(Specification.class), any(Pageable.class)))
                .willReturn(new PageImpl<>(transactions));
    }

    private TransactionFilterRequest noFilters() {
        return new TransactionFilterRequest(null, null, null, null, null, null, null);
    }

    @Test
    @DisplayName("exporta com BOM, cabeçalho, data e valor pt-BR com sinal")
    void export_formatoPtBrComSinal() {
        givenTransactions(List.of(
                transaction(TransactionType.INCOME, "6500.00", "Salário",
                        LocalDate.of(2026, 3, 5)),
                transaction(TransactionType.EXPENSE, "1234.56", "Mercado",
                        LocalDate.of(2026, 3, 10))
        ));

        TransactionExportService.ExportedCsv csv = service.export(noFilters());

        assertThat(csv.filename()).isEqualTo("fintrack-transacoes-2026-03-15.csv");
        String content = new String(csv.content(), StandardCharsets.UTF_8);
        assertThat(content).startsWith("\uFEFFData;Descrição;Categoria;Conta;Tipo;Valor\r\n");
        assertThat(content).contains(
                "05/03/2026;Salário;Alimentação;Conta Corrente;Receita;6.500,00\r\n");
        // Despesa sai negativa, como no extrato do banco.
        assertThat(content).contains(
                "10/03/2026;Mercado;Alimentação;Conta Corrente;Despesa;-1.234,56\r\n");
    }

    @Test
    @DisplayName("descrição com separador, aspas e quebra de linha vai escapada")
    void export_escapeDeCampos() {
        givenTransactions(List.of(
                transaction(TransactionType.EXPENSE, "50.00",
                        "Padaria; \"do Zé\"\ncentro", LocalDate.of(2026, 3, 10))
        ));

        String content = new String(
                service.export(noFilters()).content(), StandardCharsets.UTF_8);

        assertThat(content).contains("\"Padaria; \"\"do Zé\"\"\ncentro\"");
    }

    @Test
    @DisplayName("sem transações nos filtros, o arquivo sai só com o cabeçalho")
    void export_semResultadosSoCabecalho() {
        // É também o caso de filtrar por conta/categoria de outra
        // pessoa: a consulta é restrita ao dono e nada casa.
        givenTransactions(List.of());

        String content = new String(
                service.export(noFilters()).content(), StandardCharsets.UTF_8);

        assertThat(content).isEqualTo(
                "\uFEFFData;Descrição;Categoria;Conta;Tipo;Valor\r\n");
    }

    @Test
    @DisplayName("passou do teto de linhas, recusa em vez de truncar")
    void export_acimaDoTetoRecusa() {
        Transaction one = transaction(TransactionType.EXPENSE, "10.00",
                "Mercado", LocalDate.of(2026, 3, 10));
        givenTransactions(Collections.nCopies(
                TransactionExportService.MAX_ROWS + 1, one));

        assertThatThrownBy(() -> service.export(noFilters()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Estreite o período");
    }

    @Test
    @DisplayName("consulta pede uma linha a mais que o teto, em ordem cronológica")
    void export_consultaComTetoEOrdem() {
        givenTransactions(List.of());

        service.export(noFilters());

        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(transactionRepository).findAll(any(Specification.class), pageable.capture());
        assertThat(pageable.getValue().getPageSize())
                .isEqualTo(TransactionExportService.MAX_ROWS + 1);
        assertThat(pageable.getValue().getSort().getOrderFor("date").isAscending()).isTrue();
        // Recorrentes vencidas entram antes de exportar, como na listagem.
        verify(recurringTransactionService).generateDue(user);
    }

    @Test
    @DisplayName("arquivo exportado é relido pela importação (ida e volta)")
    void export_idaEVoltaComImportacao() {
        givenTransactions(List.of(
                transaction(TransactionType.INCOME, "6500.00", "Salário",
                        LocalDate.of(2026, 3, 5)),
                transaction(TransactionType.EXPENSE, "1234.56", "Mercado; semanal",
                        LocalDate.of(2026, 3, 10))
        ));

        byte[] exported = service.export(noFilters()).content();
        List<CsvStatementParser.ParsedRow> rows = new CsvStatementParser()
                .parse(exported, LocalDate.of(2026, 3, 15));

        assertThat(rows).hasSize(2);
        assertThat(rows).allMatch(CsvStatementParser.ParsedRow::isValid);
        assertThat(rows.get(0).type()).isEqualTo(TransactionType.INCOME);
        assertThat(rows.get(0).amount()).isEqualByComparingTo("6500.00");
        assertThat(rows.get(0).date()).isEqualTo(LocalDate.of(2026, 3, 5));
        assertThat(rows.get(1).type()).isEqualTo(TransactionType.EXPENSE);
        assertThat(rows.get(1).amount()).isEqualByComparingTo("1234.56");
        assertThat(rows.get(1).description()).isEqualTo("Mercado; semanal");
    }

    // O record guarda o conteúdo num array, então equals/hashCode
    // foram sobrescritos para comparar o conteúdo, não a referência
    // do array. Estes dois testes travam esse comportamento.
    @Test
    @DisplayName("arquivos com mesmo nome e conteúdo são iguais e têm o mesmo hash")
    void exportedCsv_sameNameAndContent_areEqualWithSameHash() {
        TransactionExportService.ExportedCsv first =
                new TransactionExportService.ExportedCsv(
                        "fintrack-transacoes-2026-03-15.csv",
                        "conteúdo".getBytes(StandardCharsets.UTF_8));
        TransactionExportService.ExportedCsv second =
                new TransactionExportService.ExportedCsv(
                        "fintrack-transacoes-2026-03-15.csv",
                        "conteúdo".getBytes(StandardCharsets.UTF_8));

        assertThat(first).isEqualTo(second);
        assertThat(first.hashCode()).isEqualTo(second.hashCode());
        // O toString mostra nome e tamanho, sem despejar o arquivo
        // inteiro num log.
        assertThat(first.toString()).isEqualTo(
                "ExportedCsv[filename=fintrack-transacoes-2026-03-15.csv, content="
                        + first.content().length + " bytes]");
    }

    @Test
    @DisplayName("nome ou conteúdo diferente, null e outro tipo não são iguais")
    void exportedCsv_differentNameOrContent_areNotEqual() {
        TransactionExportService.ExportedCsv csv =
                new TransactionExportService.ExportedCsv(
                        "a.csv", "um".getBytes(StandardCharsets.UTF_8));

        assertThat(csv).isNotEqualTo(new TransactionExportService.ExportedCsv(
                "b.csv", "um".getBytes(StandardCharsets.UTF_8)));
        assertThat(csv).isNotEqualTo(new TransactionExportService.ExportedCsv(
                "a.csv", "dois".getBytes(StandardCharsets.UTF_8)));
        assertThat(csv).isNotEqualTo(null);
        assertThat(csv).isNotEqualTo("a.csv");
    }
}
