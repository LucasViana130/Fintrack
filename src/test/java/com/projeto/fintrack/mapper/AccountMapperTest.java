package com.projeto.fintrack.mapper;

import com.projeto.fintrack.domain.entity.Account;
import com.projeto.fintrack.domain.entity.Category;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.enums.AccountRole;
import com.projeto.fintrack.dto.response.AccountResponse;
import com.projeto.fintrack.dto.response.CategoryResponse;
import com.projeto.fintrack.support.TestFixtures;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Testes dos mappers que têm lógica própria (não só cópia de campos).
 *
 * <p>Usamos as classes {@code *MapperImpl} geradas pelo MapStruct, sem
 * Spring: são objetos simples, instanciáveis com {@code new}. O
 * mapeamento trivial campo a campo não é testado aqui — ele é coberto
 * pelos testes de API, que conferem o JSON de ponta a ponta.
 */
class AccountMapperTest {

    private final AccountMapper accountMapper = new AccountMapperImpl();
    private final CategoryMapper categoryMapper = new CategoryMapperImpl();

    @Test
    @DisplayName("toResponseWithBalance injeta o saldo recebido na resposta")
    void toResponseWithBalance_withBalance_injectsBalanceIntoResponse() {
        User user = TestFixtures.user(1L);
        Account account = TestFixtures.account(10L, user);

        AccountResponse response =
                accountMapper.toResponseWithBalance(
                        account, new BigDecimal("-150.00"), AccountRole.EDITOR, true);

        // O saldo não existe na entidade: ele é calculado no service e
        // entra na resposta por este método. Todos os outros campos vêm
        // da conta, na ordem do record de resposta.
        assertThat(response.id()).isEqualTo(10L);
        assertThat(response.name()).isEqualTo("Conta Corrente");
        assertThat(response.type()).isEqualTo(account.getType());
        assertThat(response.description()).isEqualTo("Conta principal");
        assertThat(response.active()).isTrue();
        assertThat(response.balance()).isEqualByComparingTo("-150.00");
        // Papel e marca de compartilhada vêm de quem chama; o nome do
        // dono, da própria conta.
        assertThat(response.role()).isEqualTo(AccountRole.EDITOR);
        assertThat(response.ownerName()).isEqualTo(user.getName());
        assertThat(response.shared()).isTrue();
    }

    @Test
    @DisplayName("toResponse sem saldo deixa o campo balance nulo")
    void toResponse_withoutBalance_leavesBalanceNull() {
        // É assim que a conta aparece aninhada dentro de uma transação:
        // sem saldo, porque ali ele não faz sentido.
        Account account = TestFixtures.account(10L, TestFixtures.user(1L));

        AccountResponse response = accountMapper.toResponse(account);

        assertThat(response.id()).isEqualTo(10L);
        assertThat(response.balance()).isNull();
        // Aninhada, a conta não resolve papel de quem chama nem marca
        // de compartilhada; o nome do dono continua vindo da conta.
        assertThat(response.role()).isNull();
        assertThat(response.ownerName()).isNotBlank();
        assertThat(response.shared()).isFalse();
    }

    @Test
    @DisplayName("categoria sem dono é marcada como padrão na resposta")
    void categoryToResponse_defaultCategory_marksIsDefaultTrue() {
        Category defaultCategory = TestFixtures.defaultCategory(1L);

        CategoryResponse response = categoryMapper.toResponse(defaultCategory);

        assertThat(response.isDefault()).isTrue();
    }

    @Test
    @DisplayName("categoria com dono não é marcada como padrão")
    void categoryToResponse_ownCategory_marksIsDefaultFalse() {
        Category ownCategory = TestFixtures.category(20L, TestFixtures.user(1L));

        CategoryResponse response = categoryMapper.toResponse(ownCategory);

        assertThat(response.isDefault()).isFalse();
    }
}
