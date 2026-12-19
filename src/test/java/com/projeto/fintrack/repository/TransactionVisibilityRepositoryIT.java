package com.projeto.fintrack.repository;

import com.projeto.fintrack.domain.entity.Account;
import com.projeto.fintrack.domain.entity.Category;
import com.projeto.fintrack.domain.entity.Transaction;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.enums.ShareRole;
import com.projeto.fintrack.repository.spec.TransactionSpec;
import com.projeto.fintrack.support.AbstractRepositoryIT;
import com.projeto.fintrack.support.TestFixtures;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.data.domain.PageRequest;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Testes de integração da visibilidade das transações, contra
 * PostgreSQL de verdade (Testcontainers + Flyway).
 *
 * <p>O predicado da {@link TransactionSpec} é a regra central da
 * fatia: transação aparece para quem tem acesso à conta, não só para
 * quem lançou. Um mock não prova subconsulta {@code EXISTS} — aqui,
 * quem responde é o banco, com dona, editor, leitor e terceira
 * pessoa de verdade.
 */
class TransactionVisibilityRepositoryIT extends AbstractRepositoryIT {

    @Autowired
    private TestEntityManager entityManager;
    @Autowired
    private TransactionRepository transactionRepository;

    private User persistUser(String name) {
        User user = TestFixtures.user();
        user.setName(name);
        return entityManager.persist(user);
    }

    private List<Long> visibleTransactionIds(User user) {
        return transactionRepository.findAll(
                        TransactionSpec.filter(user.getId(), null, null, null, null, null),
                        PageRequest.of(0, 50))
                .map(Transaction::getId)
                .getContent();
    }

    @Test
    @DisplayName("dona, editor e leitor veem os lançamentos um do outro; terceira não vê nada")
    void spec_sharedAccount_visibilityByAccountAccess() {
        User owner = persistUser("Dona");
        User editor = persistUser("Editor");
        User viewer = persistUser("Leitora");
        User outsider = persistUser("Terceira");

        Account shared = entityManager.persist(TestFixtures.account(owner));
        Category ownerCategory = entityManager.persist(TestFixtures.category(owner));
        entityManager.persist(TestFixtures.accountShare(shared, editor, ShareRole.EDITOR));
        entityManager.persist(TestFixtures.accountShare(shared, viewer, ShareRole.VIEWER));

        // Um lançamento da dona e um do editor, na mesma conta.
        Transaction byOwner = entityManager.persist(
                TestFixtures.transaction(owner, shared, ownerCategory));
        Transaction byEditor = entityManager.persist(
                TestFixtures.transaction(editor, shared, ownerCategory));

        // E um lançamento privado do editor, na conta só dele: não
        // pode vazar para a dona nem para a leitora.
        Account editorOwn = entityManager.persist(TestFixtures.account(editor));
        Category editorCategory = entityManager.persist(TestFixtures.category(editor));
        Transaction editorPrivate = entityManager.persist(
                TestFixtures.transaction(editor, editorOwn, editorCategory));

        entityManager.flush();
        entityManager.clear();

        assertThat(visibleTransactionIds(owner))
                .containsExactlyInAnyOrder(byOwner.getId(), byEditor.getId());
        assertThat(visibleTransactionIds(editor))
                .containsExactlyInAnyOrder(byOwner.getId(), byEditor.getId(), editorPrivate.getId());
        assertThat(visibleTransactionIds(viewer))
                .containsExactlyInAnyOrder(byOwner.getId(), byEditor.getId());
        assertThat(visibleTransactionIds(outsider)).isEmpty();
    }

    @Test
    @DisplayName("conta desativada some para convidado, mas a dona continua vendo")
    void spec_deactivatedSharedAccount_hiddenFromGuestOnly() {
        User owner = persistUser("Dona");
        User viewer = persistUser("Leitora");

        Account shared = TestFixtures.account(owner);
        shared.setActive(false);
        entityManager.persist(shared);
        Category ownerCategory = entityManager.persist(TestFixtures.category(owner));
        entityManager.persist(TestFixtures.accountShare(shared, viewer, ShareRole.VIEWER));
        Transaction transaction = entityManager.persist(
                TestFixtures.transaction(owner, shared, ownerCategory));

        entityManager.flush();
        entityManager.clear();

        assertThat(visibleTransactionIds(owner)).containsExactly(transaction.getId());
        assertThat(visibleTransactionIds(viewer)).isEmpty();
    }
}
