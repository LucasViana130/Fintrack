package com.projeto.fintrack.service;

import com.projeto.fintrack.domain.entity.Account;
import com.projeto.fintrack.domain.entity.Category;
import com.projeto.fintrack.domain.entity.Transaction;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.enums.AccountRole;
import com.projeto.fintrack.domain.enums.ImportRowStatus;
import com.projeto.fintrack.domain.enums.TransactionType;
import com.projeto.fintrack.domain.exception.BusinessException;
import com.projeto.fintrack.domain.exception.ForbiddenException;
import com.projeto.fintrack.domain.exception.ResourceNotFoundException;
import com.projeto.fintrack.dto.request.ImportTransactionsRequest;
import com.projeto.fintrack.dto.response.ImportPreviewResponse;
import com.projeto.fintrack.repository.CategoryRepository;
import com.projeto.fintrack.repository.TransactionRepository;
import com.projeto.fintrack.support.TestFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Testes da importação em duas etapas: a prévia marca duplicadas e
 * erros sem gravar nada, e a confirmação grava tudo ou nada.
 */
@ExtendWith(MockitoExtension.class)
class TransactionImportServiceTest {

    @Mock
    private TransactionRepository transactionRepository;
    @Mock
    private AccountAccessService accountAccessService;
    @Mock
    private CategoryRepository categoryRepository;
    @Mock
    private UserService userService;
    @Mock
    private BudgetAlertService budgetAlertService;

    private TransactionImportService service;
    private User user;
    private Account account;
    private Category expenseCategory;
    private Category incomeCategory;

    @BeforeEach
    void setUp() {
        // Relógio fixo em 15/03/2026: "hoje" não muda conforme o dia
        // em que o teste roda.
        Clock clock = Clock.fixed(
                LocalDate.of(2026, 3, 15).atStartOfDay(ZoneId.of("America/Sao_Paulo")).toInstant(),
                ZoneId.of("America/Sao_Paulo"));
        service = new TransactionImportService(transactionRepository, accountAccessService,
                categoryRepository, userService, new CsvStatementParser(), clock, budgetAlertService);

        user = TestFixtures.user(1L);
        account = TestFixtures.account(10L, user);
        expenseCategory = TestFixtures.category(20L, user);
        incomeCategory = TestFixtures.category(21L, user);
        incomeCategory.setType(TransactionType.INCOME);
        incomeCategory.setName("Salário");

        given(userService.getAuthenticatedUser()).willReturn(user);
    }

    // Acesso de dono à conta 10, como o serviço de acesso devolveria.
    private void ownerAccess() {
        given(accountAccessService.requireAccess(10L, user, AccountRole.EDITOR))
                .willReturn(new AccountAccessService.AccountAccess(account, AccountRole.OWNER));
    }

    private MockMultipartFile csvFile(String content) {
        return new MockMultipartFile("file", "extrato.csv", "text/csv",
                content.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("prévia marca duplicada já lançada, repetida no arquivo e erro de linha")
    void preview_marksDuplicatesAndErrors() {
        ownerAccess();
        // Já existe "Mercado" de 150 em 10/03 nesta conta.
        given(transactionRepository.findExistingForImport(anyLong(), any(), any()))
                .willReturn(List.<Object[]>of(new Object[]{
                        LocalDate.of(2026, 3, 10), new BigDecimal("150.00"),
                        TransactionType.EXPENSE, "Mercado"}));

        ImportPreviewResponse preview = service.preview(csvFile("""
                data;descricao;valor
                10/03/2026;Mercado;-150,00
                11/03/2026;Padaria;-25,90
                11/03/2026;Padaria;-25,90
                12/03/2026;Quebrada;xyz
                """), 10L);

        assertThat(preview.rows()).extracting(
                        ImportPreviewResponse.ImportPreviewRowResponse::status)
                .containsExactly(ImportRowStatus.DUPLICATE, ImportRowStatus.OK,
                        ImportRowStatus.DUPLICATE, ImportRowStatus.ERROR);
        assertThat(preview.summary().total()).isEqualTo(4);
        assertThat(preview.summary().ok()).isEqualTo(1);
        assertThat(preview.summary().duplicates()).isEqualTo(2);
        assertThat(preview.summary().errors()).isEqualTo(1);
        verify(transactionRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("prévia em conta de outro usuário responde 404")
    void preview_otherUserAccount_notFound() {
        given(accountAccessService.requireAccess(99L, user, AccountRole.EDITOR))
                .willThrow(new ResourceNotFoundException("Conta", 99L));

        assertThatThrownBy(() -> service.preview(csvFile("data;descricao;valor\n"), 99L))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("arquivo acima de 1 MB é recusado na prévia")
    void preview_fileTooLarge_businessError() {
        ownerAccess();
        byte[] big = new byte[(int) TransactionImportService.MAX_FILE_SIZE_BYTES + 1];
        MockMultipartFile file = new MockMultipartFile("file", "extrato.csv", "text/csv", big);

        assertThatThrownBy(() -> service.preview(file, 10L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("1 MB");
    }

    @Test
    @DisplayName("importar salva todas as linhas confirmadas")
    void importRows_savesAll() {
        ownerAccess();
        given(categoryRepository.findAvailableByIdForUser(20L, 1L))
                .willReturn(Optional.of(expenseCategory));
        given(categoryRepository.findAvailableByIdForUser(21L, 1L))
                .willReturn(Optional.of(incomeCategory));

        var request = new ImportTransactionsRequest(10L, List.of(
                new ImportTransactionsRequest.ImportRowRequest(
                        LocalDate.of(2026, 3, 11), "Padaria",
                        new BigDecimal("25.90"), TransactionType.EXPENSE, 20L),
                new ImportTransactionsRequest.ImportRowRequest(
                        LocalDate.of(2026, 3, 10), "Salário",
                        new BigDecimal("5000.00"), TransactionType.INCOME, 21L)));

        assertThat(service.importRows(request).imported()).isEqualTo(2);

        ArgumentCaptor<List<Transaction>> captor = ArgumentCaptor.forClass(List.class);
        verify(transactionRepository).saveAll(captor.capture());
        assertThat(captor.getValue()).hasSize(2);
        assertThat(captor.getValue().get(0).getAccount()).isEqualTo(account);
        assertThat(captor.getValue().get(1).getType()).isEqualTo(TransactionType.INCOME);
        // Checagem centralizada de alertas: uma vez só, depois do lote.
        verify(budgetAlertService).checkAfterExpenseChange(anyCollection());
    }

    @Test
    @DisplayName("categoria de tipo divergente falha a importação inteira, nada é salvo")
    void importRows_categoryTypeMismatch_savesNothing() {
        ownerAccess();
        given(categoryRepository.findAvailableByIdForUser(20L, 1L))
                .willReturn(Optional.of(expenseCategory));
        // Segunda linha é receita mas aponta para categoria de despesa.
        given(categoryRepository.findAvailableByIdForUser(21L, 1L))
                .willReturn(Optional.of(expenseCategory));

        var request = new ImportTransactionsRequest(10L, List.of(
                new ImportTransactionsRequest.ImportRowRequest(
                        LocalDate.of(2026, 3, 11), "Padaria",
                        new BigDecimal("25.90"), TransactionType.EXPENSE, 20L),
                new ImportTransactionsRequest.ImportRowRequest(
                        LocalDate.of(2026, 3, 10), "Salário",
                        new BigDecimal("5000.00"), TransactionType.INCOME, 21L)));

        assertThatThrownBy(() -> service.importRows(request))
                .isInstanceOf(BusinessException.class);
        verify(transactionRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("importar em conta de outro usuário responde 404 e nada é salvo")
    void importRows_otherUserAccount_notFound() {
        given(accountAccessService.requireAccess(99L, user, AccountRole.EDITOR))
                .willThrow(new ResourceNotFoundException("Conta", 99L));

        var request = new ImportTransactionsRequest(99L, List.of(
                new ImportTransactionsRequest.ImportRowRequest(
                        LocalDate.of(2026, 3, 11), "Padaria",
                        new BigDecimal("25.90"), TransactionType.EXPENSE, 20L)));

        assertThatThrownBy(() -> service.importRows(request))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(transactionRepository, never()).saveAll(any());
    }

    // ---------- conta compartilhada ----------

    @Test
    @DisplayName("editor importa na conta compartilhada com categoria do dono da conta")
    void importRows_editorInSharedAccount_usesOwnerCategoryBook() {
        User owner = TestFixtures.user(2L);
        Account shared = TestFixtures.account(10L, owner);
        Category ownerCategory = TestFixtures.category(20L, owner);
        given(accountAccessService.requireAccess(10L, user, AccountRole.EDITOR))
                .willReturn(new AccountAccessService.AccountAccess(shared, AccountRole.EDITOR));
        // A busca de categoria é pelo dono da conta (2), não pelo editor (1).
        given(categoryRepository.findAvailableByIdForUser(20L, 2L))
                .willReturn(Optional.of(ownerCategory));

        var request = new ImportTransactionsRequest(10L, List.of(
                new ImportTransactionsRequest.ImportRowRequest(
                        LocalDate.of(2026, 3, 11), "Mercado",
                        new BigDecimal("150.00"), TransactionType.EXPENSE, 20L)));

        assertThat(service.importRows(request).imported()).isEqualTo(1);

        ArgumentCaptor<List<Transaction>> captor = ArgumentCaptor.forClass(List.class);
        verify(transactionRepository).saveAll(captor.capture());
        Transaction saved = captor.getValue().get(0);
        assertThat(saved.getAccount()).isEqualTo(shared);
        // Autoria é de quem importou; visibilidade é pela conta.
        assertThat(saved.getCreatedBy()).isEqualTo(user);
        assertThat(saved.getCategory()).isEqualTo(ownerCategory);
        verify(categoryRepository, never()).findAvailableByIdForUser(20L, 1L);
    }

    @Test
    @DisplayName("categoria própria do editor na conta compartilhada responde 404")
    void importRows_editorOwnCategoryInSharedAccount_notFound() {
        User owner = TestFixtures.user(2L);
        Account shared = TestFixtures.account(10L, owner);
        given(accountAccessService.requireAccess(10L, user, AccountRole.EDITOR))
                .willReturn(new AccountAccessService.AccountAccess(shared, AccountRole.EDITOR));
        // Categoria 30 é do editor: no livro-caixa do dono ela não existe.
        given(categoryRepository.findAvailableByIdForUser(30L, 2L))
                .willReturn(Optional.empty());

        var request = new ImportTransactionsRequest(10L, List.of(
                new ImportTransactionsRequest.ImportRowRequest(
                        LocalDate.of(2026, 3, 11), "Mercado",
                        new BigDecimal("150.00"), TransactionType.EXPENSE, 30L)));

        assertThatThrownBy(() -> service.importRows(request))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(transactionRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("leitor não importa nem faz prévia: 403")
    void previewAndImport_reader_forbidden() {
        given(accountAccessService.requireAccess(10L, user, AccountRole.EDITOR))
                .willThrow(new ForbiddenException(
                        "Você não tem permissão para realizar esta ação nesta conta."));

        assertThatThrownBy(() -> service.preview(csvFile("data;descricao;valor\n"), 10L))
                .isInstanceOf(ForbiddenException.class);

        var request = new ImportTransactionsRequest(10L, List.of(
                new ImportTransactionsRequest.ImportRowRequest(
                        LocalDate.of(2026, 3, 11), "Mercado",
                        new BigDecimal("150.00"), TransactionType.EXPENSE, 20L)));
        assertThatThrownBy(() -> service.importRows(request))
                .isInstanceOf(ForbiddenException.class);
        verify(transactionRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("prévia do editor marca duplicada que o dono já lançou na conta")
    void preview_editor_duplicateIsByAccountNotAuthor() {
        User owner = TestFixtures.user(2L);
        Account shared = TestFixtures.account(10L, owner);
        given(accountAccessService.requireAccess(10L, user, AccountRole.EDITOR))
                .willReturn(new AccountAccessService.AccountAccess(shared, AccountRole.EDITOR));
        // A consulta de duplicidade é só pela conta: a linha que o
        // dono lançou volta e marca a do arquivo como duplicada.
        given(transactionRepository.findExistingForImport(eq(10L), any(), any()))
                .willReturn(List.<Object[]>of(new Object[]{
                        LocalDate.of(2026, 3, 10), new BigDecimal("150.00"),
                        TransactionType.EXPENSE, "Mercado"}));

        ImportPreviewResponse preview = service.preview(csvFile("""
                data;descricao;valor
                10/03/2026;Mercado;-150,00
                """), 10L);

        assertThat(preview.rows()).singleElement()
                .extracting(ImportPreviewResponse.ImportPreviewRowResponse::status)
                .isEqualTo(ImportRowStatus.DUPLICATE);
    }
}
