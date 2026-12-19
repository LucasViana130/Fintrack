package com.projeto.fintrack.controller;

import com.projeto.fintrack.dto.request.CategoryRequest;
import com.projeto.fintrack.dto.response.CategoryResponse;
import com.projeto.fintrack.service.CategoryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/categories")
@RequiredArgsConstructor
@Tag(name = "Categorias", description = "Gerenciamento de categorias")
@SecurityRequirement(name = "Bearer Authentication")
public class CategoryController {

    private final CategoryService categoryService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Criar categoria personalizada")
    public CategoryResponse create(@Valid @RequestBody CategoryRequest request) {
        return categoryService.create(request);
    }

    @GetMapping
    @Operation(summary = "Listar categorias padrão + personalizadas",
            description = "Sem accountId, as personalizadas são as do usuário. "
                    + "Com accountId de uma conta acessível (própria ou compartilhada), "
                    + "são as do dono da conta: é a lista para lançar nela.")
    public List<CategoryResponse> listAll(
            @RequestParam(required = false) Long accountId) {
        return categoryService.listAll(accountId);
    }

    @GetMapping("/{id}")
    @Operation(summary = "Buscar categoria por ID")
    public CategoryResponse findById(@PathVariable Long id) {
        return categoryService.findById(id);
    }

    @PutMapping("/{id}")
    @Operation(summary = "Atualizar categoria personalizada", description = "O tipo da categoria não pode ser alterado após a criação; enviar um tipo diferente retorna 400.")
    public CategoryResponse update(@PathVariable Long id, @Valid @RequestBody CategoryRequest request) {
        return categoryService.update(id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Desativar categoria personalizada")
    public void deactivate(@PathVariable Long id) {
        categoryService.deactivate(id);
    }
}
