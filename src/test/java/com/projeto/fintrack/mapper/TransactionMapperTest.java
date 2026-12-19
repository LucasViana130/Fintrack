package com.projeto.fintrack.mapper;

import com.projeto.fintrack.domain.entity.Account;
import com.projeto.fintrack.domain.entity.Category;
import com.projeto.fintrack.domain.entity.Transaction;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.enums.AccountRole;
import com.projeto.fintrack.dto.response.TransactionResponse;
import com.projeto.fintrack.support.TestFixtures;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Teste do {@link TransactionMapper} nos campos do compartilhamento:
 * a autoria vem do lançamento e o papel de quem chama entra por fora,
 * porque nenhum dos dois é cópia trivial de campo da entidade.
 */
class TransactionMapperTest {

    private final TransactionMapper transactionMapper = mapperComDependencias();

    // O MapStruct com componentModel "spring" injeta os mappers
    // aninhados por campo; sem Spring, preenchemos os campos na mão.
    private static TransactionMapper mapperComDependencias() {
        TransactionMapperImpl impl = new TransactionMapperImpl();
        try {
            var accountMapper = TransactionMapperImpl.class.getDeclaredField("accountMapper");
            accountMapper.setAccessible(true);
            accountMapper.set(impl, new AccountMapperImpl());
            var categoryMapper = TransactionMapperImpl.class.getDeclaredField("categoryMapper");
            categoryMapper.setAccessible(true);
            categoryMapper.set(impl, new CategoryMapperImpl());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        return impl;
    }

    @Test
    @DisplayName("resposta traz quem lançou e o papel de quem chama na conta")
    void toResponse_withRole_injectsAuthorNameAndAccountRole() {
        User owner = TestFixtures.user(2L);
        owner.setName("Dona da Conta");
        User editor = TestFixtures.user(1L);
        editor.setName("Editor Convidado");
        Account shared = TestFixtures.account(10L, owner);
        Category ownerCategory = TestFixtures.category(20L, owner);
        Transaction transaction = TestFixtures.transaction(editor, shared, ownerCategory);
        transaction.setId(99L);

        TransactionResponse response =
                transactionMapper.toResponse(transaction, AccountRole.EDITOR);

        assertThat(response.createdByName()).isEqualTo("Editor Convidado");
        assertThat(response.accountRole()).isEqualTo(AccountRole.EDITOR);
        // A conta aninhada continua dizendo de quem ela é.
        assertThat(response.account().ownerName()).isEqualTo("Dona da Conta");
    }
}
