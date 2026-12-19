package com.projeto.fintrack.service;

import com.projeto.fintrack.domain.entity.Account;
import com.projeto.fintrack.domain.entity.Category;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.enums.AccountRole;
import com.projeto.fintrack.domain.enums.TransactionType;
import com.projeto.fintrack.domain.exception.BusinessException;
import com.projeto.fintrack.domain.exception.ResourceNotFoundException;
import com.projeto.fintrack.dto.request.CategoryRequest;
import com.projeto.fintrack.dto.response.CategoryResponse;
import com.projeto.fintrack.mapper.CategoryMapper;
import com.projeto.fintrack.repository.CategoryRepository;
import com.projeto.fintrack.support.TestFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Testes unitários do {@link CategoryService} (repositório e mapper mockados).
 *
 * <p>O ponto mais importante aqui é a assimetria das categorias padrão
 * (as do sistema, sem dono): elas aparecem na leitura e podem ser usadas
 * em transações, mas ninguém pode editá-las ou desativá-las — para a
 * escrita, elas simplesmente "não existem". Nome duplicado é checado só
 * entre as categorias do próprio usuário, em qualquer status.
 */
@ExtendWith(MockitoExtension.class)
class CategoryServiceTest {

    @Mock
    private CategoryRepository categoryRepository;
    @Mock
    private CategoryMapper categoryMapper;
    @Mock
    private UserService userService;
    @Mock
    private AccountAccessService accountAccessService;

    @InjectMocks
    private CategoryService service;

    private User user;
    private Category category;

    @BeforeEach
    void setUp() {
        user = TestFixtures.user(1L);
        category = TestFixtures.category(20L, user);
        given(userService.getAuthenticatedUser()).willReturn(user);
    }

    // ---------- create ----------

    @Test
    @DisplayName("cria categoria própria ativa com os dados da requisição")
    void create_validRequest_savesOwnActiveCategory() {
        Category saved = TestFixtures.category(20L, user);
        CategoryResponse expected = response(20L, "Alimentação", false);
        given(categoryRepository.existsByNameAndUserId("Alimentação", 1L)).willReturn(false);
        given(categoryRepository.save(any(Category.class))).willReturn(saved);
        given(categoryMapper.toResponse(saved)).willReturn(expected);

        CategoryResponse result = service.create(TestFixtures.categoryRequest());

        assertThat(result).isEqualTo(expected);
        ArgumentCaptor<Category> captor = ArgumentCaptor.forClass(Category.class);
        verify(categoryRepository).save(captor.capture());
        Category persisted = captor.getValue();
        // Categoria criada pela API sempre tem dono: nunca é "padrão".
        assertThat(persisted.getUser()).isEqualTo(user);
        assertThat(persisted.getName()).isEqualTo("Alimentação");
        assertThat(persisted.getType()).isEqualTo(TransactionType.EXPENSE);
        assertThat(persisted.getColor()).isEqualTo("#F44336");
        assertThat(persisted.getActive()).isTrue();
    }

    @Test
    @DisplayName("rejeita nome duplicado entre as categorias do usuário")
    void create_duplicateName_throwsBusinessException() {
        given(categoryRepository.existsByNameAndUserId("Alimentação", 1L)).willReturn(true);

        assertThatThrownBy(() -> service.create(TestFixtures.categoryRequest()))
                .isInstanceOf(BusinessException.class)
                .hasMessage("Você já possui uma categoria com este nome.");
        verify(categoryRepository, never()).save(any());
    }

    // ---------- listAll e findById (leitura inclui as padrão) ----------

    @Test
    @DisplayName("lista categorias disponíveis, incluindo as padrão")
    void listAll_availableCategories_returnsMappedList() {
        Category defaultCategory = TestFixtures.defaultCategory(1L);
        CategoryResponse defaultResponse = response(1L, "Alimentação", true);
        CategoryResponse ownResponse = response(20L, "Alimentação", false);
        given(categoryRepository.findAllAvailableForUser(1L))
                .willReturn(List.of(defaultCategory, category));
        given(categoryMapper.toResponse(defaultCategory)).willReturn(defaultResponse);
        given(categoryMapper.toResponse(category)).willReturn(ownResponse);

        assertThat(service.listAll(null)).containsExactly(defaultResponse, ownResponse);
    }

    @Test
    @DisplayName("com accountId compartilhado, lista padrão + categorias da dona da conta")
    void listAll_sharedAccountId_returnsOwnerCategories() {
        // Conta 10 da dona (usuária 2), compartilhada com o usuário 1
        // como leitor: a lista para lançar nela é o livro-caixa dela.
        User owner = TestFixtures.user(2L);
        Account shared = TestFixtures.account(10L, owner);
        Category ownerCategory = TestFixtures.category(20L, owner);
        CategoryResponse ownerResponse = response(20L, "Alimentação", false);
        given(accountAccessService.requireAccess(10L, user, AccountRole.VIEWER))
                .willReturn(new AccountAccessService.AccountAccess(shared, AccountRole.VIEWER));
        given(categoryRepository.findAllAvailableForUser(2L)).willReturn(List.of(ownerCategory));
        given(categoryMapper.toResponse(ownerCategory)).willReturn(ownerResponse);

        assertThat(service.listAll(10L)).containsExactly(ownerResponse);
    }

    @Test
    @DisplayName("com accountId sem acesso, listar categorias responde 404")
    void listAll_outsiderAccountId_throwsResourceNotFound() {
        given(accountAccessService.requireAccess(10L, user, AccountRole.VIEWER))
                .willThrow(new ResourceNotFoundException("Conta", 10L));

        assertThatThrownBy(() -> service.listAll(10L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Conta com id 10 não encontrado.");
        verify(categoryRepository, never()).findAllAvailableForUser(any());
    }

    @Test
    @DisplayName("busca categoria disponível pelo id, mesmo sendo padrão")
    void findById_defaultCategory_returnsResponse() {
        Category defaultCategory = TestFixtures.defaultCategory(1L);
        CategoryResponse expected = response(1L, "Alimentação", true);
        given(categoryRepository.findAvailableByIdForUser(1L, 1L))
                .willReturn(Optional.of(defaultCategory));
        given(categoryMapper.toResponse(defaultCategory)).willReturn(expected);

        assertThat(service.findById(1L)).isEqualTo(expected);
    }

    @Test
    @DisplayName("categoria indisponível resulta em não encontrada")
    void findById_unavailable_throwsResourceNotFound() {
        given(categoryRepository.findAvailableByIdForUser(20L, 1L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.findById(20L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Categoria com id 20 não encontrado.");
    }

    // ---------- update ----------

    @Test
    @DisplayName("atualiza nome e cor da categoria própria")
    void update_validRequest_updatesNameAndColor() {
        CategoryRequest request = new CategoryRequest("Mercado", TransactionType.EXPENSE, "#00BCD4");
        CategoryResponse expected = response(20L, "Mercado", false);
        given(categoryRepository.findByIdAndUserId(20L, 1L)).willReturn(Optional.of(category));
        given(categoryRepository.existsByNameAndUserId("Mercado", 1L)).willReturn(false);
        given(categoryRepository.save(category)).willReturn(category);
        given(categoryMapper.toResponse(category)).willReturn(expected);

        CategoryResponse result = service.update(20L, request);

        assertThat(result).isEqualTo(expected);
        assertThat(category.getName()).isEqualTo("Mercado");
        assertThat(category.getColor()).isEqualTo("#00BCD4");
        assertThat(category.getType()).isEqualTo(TransactionType.EXPENSE);
    }

    @Test
    @DisplayName("atualizar sem mudar o nome não dispara a checagem de duplicidade")
    void update_sameName_doesNotCheckDuplication() {
        CategoryRequest request = new CategoryRequest("ALIMENTAÇÃO", TransactionType.EXPENSE, "#00BCD4");
        given(categoryRepository.findByIdAndUserId(20L, 1L)).willReturn(Optional.of(category));
        given(categoryRepository.save(category)).willReturn(category);
        given(categoryMapper.toResponse(category)).willReturn(response(20L, "ALIMENTAÇÃO", false));

        service.update(20L, request);

        verify(categoryRepository, never()).existsByNameAndUserId(any(), any());
        assertThat(category.getColor()).isEqualTo("#00BCD4");
    }

    @Test
    @DisplayName("rejeita atualização para nome já usado por outra categoria do usuário")
    void update_nameConflict_throwsBusinessException() {
        CategoryRequest request = new CategoryRequest("Transporte", TransactionType.EXPENSE, null);
        given(categoryRepository.findByIdAndUserId(20L, 1L)).willReturn(Optional.of(category));
        given(categoryRepository.existsByNameAndUserId("Transporte", 1L)).willReturn(true);

        assertThatThrownBy(() -> service.update(20L, request))
                .isInstanceOf(BusinessException.class)
                .hasMessage("Você já possui uma categoria com este nome.");
        verify(categoryRepository, never()).save(any());
    }

    @Test
    @DisplayName("rejeita alteração do tipo da categoria após a criação")
    void update_differentType_throwsBusinessException() {
        CategoryRequest request = new CategoryRequest("Alimentação", TransactionType.INCOME, null);
        given(categoryRepository.findByIdAndUserId(20L, 1L)).willReturn(Optional.of(category));

        assertThatThrownBy(() -> service.update(20L, request))
                .isInstanceOf(BusinessException.class)
                .hasMessage("O tipo não pode ser alterado após a criação.");
        verify(categoryRepository, never()).save(any());
    }

    @Test
    @DisplayName("categoria padrão ou de outro usuário não pode ser editada")
    void update_defaultOrAnotherUsersCategory_throwsResourceNotFound() {
        // A busca de escrita só encontra categorias próprias; a padrão
        // (sem dono) e a alheia caem no mesmo "não encontrado".
        given(categoryRepository.findByIdAndUserId(1L, 1L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.update(1L, TestFixtures.categoryRequest()))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Categoria com id 1 não encontrado.");
        verify(categoryRepository, never()).save(any());
    }

    // ---------- deactivate ----------

    @Test
    @DisplayName("desativar marca a categoria própria como inativa e salva")
    void deactivate_ownCategory_setsActiveFalseAndSaves() {
        given(categoryRepository.findByIdAndUserId(20L, 1L)).willReturn(Optional.of(category));

        service.deactivate(20L);

        assertThat(category.getActive()).isFalse();
        verify(categoryRepository).save(category);
    }

    @Test
    @DisplayName("categoria padrão ou de outro usuário não pode ser desativada")
    void deactivate_defaultOrAnotherUsersCategory_throwsResourceNotFound() {
        given(categoryRepository.findByIdAndUserId(1L, 1L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.deactivate(1L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Categoria com id 1 não encontrado.");
        verify(categoryRepository, never()).save(any());
    }

    /** Resposta mínima só para conferir o que o service devolve. */
    private CategoryResponse response(Long id, String name, boolean isDefault) {
        return new CategoryResponse(id, name, TransactionType.EXPENSE, "#F44336", true, isDefault);
    }
}
