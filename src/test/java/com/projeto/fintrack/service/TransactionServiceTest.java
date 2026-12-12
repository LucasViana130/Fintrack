package com.projeto.fintrack.service;

import com.projeto.fintrack.domain.entity.Account;
import com.projeto.fintrack.domain.entity.Category;
import com.projeto.fintrack.domain.entity.Transaction;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.enums.TransactionType;
import com.projeto.fintrack.domain.exception.BusinessException;
import com.projeto.fintrack.domain.exception.ResourceNotFoundException;
import com.projeto.fintrack.dto.request.TransactionFilterRequest;
import com.projeto.fintrack.dto.request.TransactionRequest;
import com.projeto.fintrack.dto.response.TransactionResponse;
import com.projeto.fintrack.mapper.TransactionMapper;
import com.projeto.fintrack.repository.AccountRepository;
import com.projeto.fintrack.repository.CategoryRepository;
import com.projeto.fintrack.repository.TransactionRepository;
import com.projeto.fintrack.support.TestFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Testes unitários do {@link TransactionService}: só a regra de negócio,
 * com repositórios e mapper substituídos por mocks (dublês). Nenhum
 * Spring, nenhum banco — por isso rodam em milissegundos no {@code mvn test}.
 *
 * <p>As regras centrais aqui são de isolamento e consistência: uma
 * transação só pode usar conta e categoria do próprio usuário (ou
 * categoria padrão), a conta precisa estar ativa e o tipo da transação
 * precisa combinar com o tipo da categoria. Em qualquer falha, nada
 * pode ser salvo.
 */
@ExtendWith(MockitoExtension.class)
class TransactionServiceTest {

    @Mock
    private TransactionRepository transactionRepository;
    @Mock
    private AccountRepository accountRepository;
    @Mock
    private CategoryRepository categoryRepository;
    @Mock
    private TransactionMapper transactionMapper;
    @Mock
    private UserService userService;
    // A listagem dispara a geração preguiçosa das recorrentes; aqui
    // ela é só um mock (o comportamento dela tem teste próprio).
    @Mock
    private RecurringTransactionService recurringTransactionService;

    @InjectMocks
    private TransactionService service;

    private User user;
    private Account account;
    private Category category;

    @BeforeEach
    void setUp() {
        // Cenário base: usuário 1, conta 10 ativa e categoria 20 de despesa.
        user = TestFixtures.user(1L);
        account = TestFixtures.account(10L, user);
        category = TestFixtures.category(20L, user);
        given(userService.getAuthenticatedUser()).willReturn(user);
    }

    // ---------- create ----------

    @Test
    @DisplayName("cria a transação persistindo todos os campos da requisição")
    void create_validRequest_savesTransactionWithAllFields() {
        TransactionRequest request = TestFixtures.expenseRequest(10L, 20L);
        Transaction saved = TestFixtures.transaction(user, account, category);
        saved.setId(99L);
        TransactionResponse expected = response(99L);
        given(accountRepository.findByIdAndUserId(10L, 1L)).willReturn(Optional.of(account));
        given(categoryRepository.findAvailableByIdForUser(20L, 1L)).willReturn(Optional.of(category));
        given(transactionRepository.save(any(Transaction.class))).willReturn(saved);
        given(transactionMapper.toResponse(saved)).willReturn(expected);

        TransactionResponse result = service.create(request);

        assertThat(result).isEqualTo(expected);
        // Captura a entidade que foi para o save e confere campo a campo:
        // é ela que o JPA gravaria no banco.
        ArgumentCaptor<Transaction> captor = ArgumentCaptor.forClass(Transaction.class);
        verify(transactionRepository).save(captor.capture());
        Transaction persisted = captor.getValue();
        assertThat(persisted.getUser()).isEqualTo(user);
        assertThat(persisted.getAccount()).isEqualTo(account);
        assertThat(persisted.getCategory()).isEqualTo(category);
        assertThat(persisted.getType()).isEqualTo(TransactionType.EXPENSE);
        assertThat(persisted.getAmount()).isEqualByComparingTo("150.00");
        assertThat(persisted.getDescription()).isEqualTo("Mercado");
        assertThat(persisted.getDate()).isEqualTo(TestFixtures.DEFAULT_DATE);
        assertThat(persisted.getId()).isNull();
    }

    @Test
    @DisplayName("rejeita transação em conta inexistente ou de outro usuário")
    void create_accountNotFoundOrFromAnotherUser_throwsResourceNotFound() {
        // Conta de outro usuário e conta inexistente são indistinguíveis
        // de propósito: a busca já filtra pelo dono e devolve vazio.
        given(accountRepository.findByIdAndUserId(10L, 1L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.create(TestFixtures.expenseRequest(10L, 20L)))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Conta com id 10 não encontrado.");
        verify(transactionRepository, never()).save(any());
    }

    @Test
    @DisplayName("rejeita transação em conta inativa")
    void create_inactiveAccount_throwsBusinessException() {
        account.setActive(false);
        given(accountRepository.findByIdAndUserId(10L, 1L)).willReturn(Optional.of(account));

        assertThatThrownBy(() -> service.create(TestFixtures.expenseRequest(10L, 20L)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("inativa");
        verify(transactionRepository, never()).save(any());
    }

    @Test
    @DisplayName("rejeita transação em categoria indisponível (inexistente, inativa ou de outro usuário)")
    void create_categoryUnavailable_throwsResourceNotFound() {
        // Quem decide a disponibilidade é a consulta do repositório
        // (ativa e própria ou padrão); vazio aqui vira "não encontrado".
        given(accountRepository.findByIdAndUserId(10L, 1L)).willReturn(Optional.of(account));
        given(categoryRepository.findAvailableByIdForUser(20L, 1L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.create(TestFixtures.expenseRequest(10L, 20L)))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Categoria com id 20 não encontrado.");
        verify(transactionRepository, never()).save(any());
    }

    @Test
    @DisplayName("rejeita transação cujo tipo difere do tipo da categoria")
    void create_typeDifferentFromCategory_throwsBusinessException() {
        category.setType(TransactionType.INCOME);
        given(accountRepository.findByIdAndUserId(10L, 1L)).willReturn(Optional.of(account));
        given(categoryRepository.findAvailableByIdForUser(20L, 1L)).willReturn(Optional.of(category));

        assertThatThrownBy(() -> service.create(TestFixtures.expenseRequest(10L, 20L)))
                .isInstanceOf(BusinessException.class)
                .hasMessage("O tipo da transação (EXPENSE) não é compatível com o tipo da categoria (INCOME).");
        verify(transactionRepository, never()).save(any());
    }

    // ---------- update ----------

    @Test
    @DisplayName("atualiza todos os campos da transação existente")
    void update_validRequest_updatesAllFields() {
        Transaction existing = TestFixtures.transaction(user, account, category);
        existing.setId(99L);
        Account newAccount = TestFixtures.account(11L, user);
        Category incomeCategory = TestFixtures.category(21L, user);
        incomeCategory.setType(TransactionType.INCOME);
        // No update o tipo PODE mudar, desde que combine com a categoria.
        TransactionRequest request = new TransactionRequest(11L, 21L, TransactionType.INCOME,
                new BigDecimal("3000.00"), "Salário", LocalDate.of(2026, 3, 5));
        TransactionResponse expected = response(99L);
        given(transactionRepository.findByIdAndUserId(99L, 1L)).willReturn(Optional.of(existing));
        given(accountRepository.findByIdAndUserId(11L, 1L)).willReturn(Optional.of(newAccount));
        given(categoryRepository.findAvailableByIdForUser(21L, 1L)).willReturn(Optional.of(incomeCategory));
        given(transactionRepository.save(existing)).willReturn(existing);
        given(transactionMapper.toResponse(existing)).willReturn(expected);

        TransactionResponse result = service.update(99L, request);

        assertThat(result).isEqualTo(expected);
        assertThat(existing.getAccount()).isEqualTo(newAccount);
        assertThat(existing.getCategory()).isEqualTo(incomeCategory);
        assertThat(existing.getType()).isEqualTo(TransactionType.INCOME);
        assertThat(existing.getAmount()).isEqualByComparingTo("3000.00");
        assertThat(existing.getDescription()).isEqualTo("Salário");
        assertThat(existing.getDate()).isEqualTo(LocalDate.of(2026, 3, 5));
        assertThat(existing.getUser()).isEqualTo(user);
    }

    @Test
    @DisplayName("rejeita atualização de transação inexistente ou de outro usuário")
    void update_transactionNotFound_throwsResourceNotFound() {
        given(transactionRepository.findByIdAndUserId(99L, 1L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.update(99L, TestFixtures.expenseRequest(10L, 20L)))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Transação com id 99 não encontrado.");
        verify(transactionRepository, never()).save(any());
    }

    @Test
    @DisplayName("rejeita atualização para conta inativa sem alterar a transação")
    void update_inactiveAccount_throwsBusinessExceptionAndKeepsEntityUntouched() {
        Transaction existing = TestFixtures.transaction(user, account, category);
        existing.setId(99L);
        Account inactive = TestFixtures.account(11L, user);
        inactive.setActive(false);
        given(transactionRepository.findByIdAndUserId(99L, 1L)).willReturn(Optional.of(existing));
        given(accountRepository.findByIdAndUserId(11L, 1L)).willReturn(Optional.of(inactive));

        assertThatThrownBy(() -> service.update(99L, TestFixtures.expenseRequest(11L, 20L)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("inativa");
        // A validação acontece antes dos setters: nada muda na entidade.
        assertThat(existing.getAccount()).isEqualTo(account);
        verify(transactionRepository, never()).save(any());
    }

    @Test
    @DisplayName("rejeita atualização com tipo incompatível com a categoria")
    void update_typeIncompatibleWithCategory_throwsBusinessException() {
        Transaction existing = TestFixtures.transaction(user, account, category);
        existing.setId(99L);
        category.setType(TransactionType.INCOME);
        given(transactionRepository.findByIdAndUserId(99L, 1L)).willReturn(Optional.of(existing));
        given(accountRepository.findByIdAndUserId(10L, 1L)).willReturn(Optional.of(account));
        given(categoryRepository.findAvailableByIdForUser(20L, 1L)).willReturn(Optional.of(category));

        assertThatThrownBy(() -> service.update(99L, TestFixtures.expenseRequest(10L, 20L)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("não é compatível");
        verify(transactionRepository, never()).save(any());
    }

    // ---------- findById e delete ----------

    @Test
    @DisplayName("busca a transação do próprio usuário pelo id")
    void findById_existing_returnsResponse() {
        Transaction existing = TestFixtures.transaction(user, account, category);
        existing.setId(99L);
        TransactionResponse expected = response(99L);
        given(transactionRepository.findByIdAndUserId(99L, 1L)).willReturn(Optional.of(existing));
        given(transactionMapper.toResponse(existing)).willReturn(expected);

        assertThat(service.findById(99L)).isEqualTo(expected);
    }

    @Test
    @DisplayName("transação inexistente ou de outro usuário resulta em não encontrado")
    void findById_notFound_throwsResourceNotFound() {
        given(transactionRepository.findByIdAndUserId(99L, 1L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.findById(99L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Transação com id 99 não encontrado.");
    }

    @Test
    @DisplayName("exclui a transação do próprio usuário")
    void delete_existing_deletesTransaction() {
        Transaction existing = TestFixtures.transaction(user, account, category);
        existing.setId(99L);
        given(transactionRepository.findByIdAndUserId(99L, 1L)).willReturn(Optional.of(existing));

        service.delete(99L);

        verify(transactionRepository).delete(existing);
    }

    @Test
    @DisplayName("excluir transação inexistente ou de outro usuário resulta em não encontrado")
    void delete_notFound_throwsResourceNotFound() {
        given(transactionRepository.findByIdAndUserId(99L, 1L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.delete(99L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Transação com id 99 não encontrado.");
        verify(transactionRepository, never()).delete(any(Transaction.class));
    }

    // ---------- listWithFilters ----------

    @Test
    @DisplayName("sem page e size usa página 0, tamanho 10 e ordenação por data decrescente")
    void listWithFilters_withoutPageAndSize_usesDefaultsAndDateDescSort() {
        TransactionFilterRequest filter =
                new TransactionFilterRequest(null, null, null, null, null, null, null);
        Transaction existing = TestFixtures.transaction(user, account, category);
        Page<Transaction> page = new PageImpl<>(List.of(existing));
        given(transactionRepository.findAll(any(Specification.class), any(Pageable.class)))
                .willReturn(page);
        given(transactionMapper.toResponse(existing)).willReturn(response(99L));

        Page<TransactionResponse> result = service.listWithFilters(filter);

        assertThat(result.getContent()).hasSize(1);
        // Captura a paginação enviada ao repositório para provar os padrões
        // e a ordenação estável (data, criação e id, tudo decrescente).
        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        verify(transactionRepository).findAll(any(Specification.class), captor.capture());
        Pageable pageable = captor.getValue();
        assertThat(pageable.getPageNumber()).isZero();
        assertThat(pageable.getPageSize()).isEqualTo(10);
        assertThat(pageable.getSort()).containsExactly(
                Sort.Order.desc("date"), Sort.Order.desc("createdAt"), Sort.Order.desc("id"));
    }

    @Test
    @DisplayName("respeita page e size informados no filtro")
    void listWithFilters_withPageAndSize_usesGivenValues() {
        TransactionFilterRequest filter =
                new TransactionFilterRequest(null, null, TransactionType.EXPENSE, 20L, 10L, 2, 5);
        given(transactionRepository.findAll(any(Specification.class), any(Pageable.class)))
                .willReturn(new PageImpl<>(List.of()));

        service.listWithFilters(filter);

        ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
        verify(transactionRepository).findAll(any(Specification.class), captor.capture());
        assertThat(captor.getValue().getPageNumber()).isEqualTo(2);
        assertThat(captor.getValue().getPageSize()).isEqualTo(5);
    }

    /** Resposta mínima só para conferir que o service devolve o que o mapper produz. */
    private TransactionResponse response(Long id) {
        return new TransactionResponse(id, TransactionType.EXPENSE, new BigDecimal("150.00"),
                "Mercado", TestFixtures.DEFAULT_DATE, null, null, null);
    }
}
