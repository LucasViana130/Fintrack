package com.projeto.fintrack.service;

import com.projeto.fintrack.dto.request.CategoryRequest;
import com.projeto.fintrack.dto.response.CategoryResponse;
import com.projeto.fintrack.domain.entity.Account;
import com.projeto.fintrack.domain.entity.Category;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.enums.AccountRole;
import com.projeto.fintrack.domain.exception.BusinessException;
import com.projeto.fintrack.domain.exception.ResourceNotFoundException;
import com.projeto.fintrack.mapper.CategoryMapper;
import com.projeto.fintrack.repository.CategoryRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class CategoryService {

    private final CategoryRepository categoryRepository;
    private final CategoryMapper categoryMapper;
    private final UserService userService;
    private final AccountAccessService accountAccessService;

    @Transactional
    public CategoryResponse create(CategoryRequest request) {
        User user = userService.getAuthenticatedUser();

        if (categoryRepository.existsByNameAndUserId(request.name(), user.getId())) {
            throw new BusinessException("Você já possui uma categoria com este nome.");
        }

        Category category = Category.builder()
                .user(user)
                .name(request.name())
                .type(request.type())
                .color(request.color())
                .active(true)
                .build();

        return categoryMapper.toResponse(categoryRepository.save(category));
    }

    /**
     * Categorias que a pessoa pode escolher.
     *
     * <p>Sem {@code accountId}: padrão + próprias, como sempre foi.
     * Com {@code accountId}: padrão + <b>do dono daquela conta</b>,
     * somente leitura — é a lista para lançar numa conta
     * compartilhada, onde a categoria pertence ao livro-caixa da
     * conta, não a quem lança. Exige acesso à conta (leitor também
     * lista, para entender o extrato); terceiro recebe 404.
     */
    @Transactional(readOnly = true)
    public List<CategoryResponse> listAll(Long accountId) {
        User user = userService.getAuthenticatedUser();
        Long bookOwnerId = user.getId();
        if (accountId != null) {
            Account account = accountAccessService
                    .requireAccess(accountId, user, AccountRole.VIEWER).account();
            bookOwnerId = account.getUser().getId();
        }
        return categoryRepository.findAllAvailableForUser(bookOwnerId)
                .stream()
                .map(categoryMapper::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public CategoryResponse findById(Long id) {
        User user = userService.getAuthenticatedUser();
        Category category = categoryRepository.findAvailableByIdForUser(id, user.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Categoria", id));
        return categoryMapper.toResponse(category);
    }

    @Transactional
    public CategoryResponse update(Long id, CategoryRequest request) {
        User user = userService.getAuthenticatedUser();

        Category category = categoryRepository.findByIdAndUserId(id, user.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Categoria", id));

        if (request.type() != null && request.type() != category.getType()) {
            throw new BusinessException("O tipo não pode ser alterado após a criação.");
        }

        boolean nameChanged = !category.getName().equalsIgnoreCase(request.name());
        if (nameChanged && categoryRepository.existsByNameAndUserId(request.name(), user.getId())) {
            throw new BusinessException("Você já possui uma categoria com este nome.");
        }

        category.setName(request.name());
        category.setColor(request.color());

        return categoryMapper.toResponse(categoryRepository.save(category));
    }

    @Transactional
    public void deactivate(Long id) {
        User user = userService.getAuthenticatedUser();

        Category category = categoryRepository.findByIdAndUserId(id, user.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Categoria", id));

        category.setActive(false);
        categoryRepository.save(category);
    }
}

