package com.projeto.fintrack.repository;

import com.projeto.fintrack.domain.entity.Account;
import com.projeto.fintrack.domain.entity.Category;
import com.projeto.fintrack.domain.entity.RecurringTransaction;
import com.projeto.fintrack.domain.entity.Transfer;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.enums.ShareRole;
import com.projeto.fintrack.support.AbstractRepositoryIT;
import com.projeto.fintrack.support.TestFixtures;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Testes de integração da visibilidade de transferências e
 * recorrentes, contra PostgreSQL de verdade (Testcontainers +
 * Flyway).
 *
 * <p>As consultas novas são o coração da fatia: transferência
 * visível por qualquer um dos lados (senão a drenagem do editor é
 * invisível para a dona), regra recorrente visível e gerável por
 * acesso à conta (senão a visita do convidado não coloca o extrato
 * em dia) e a desativação das regras do ex-convidado. Mock não prova
 * subconsulta {@code EXISTS} nem {@code UPDATE} em massa — aqui quem
 * responde é o banco.
 */
class TransferAndRecurringVisibilityRepositoryIT extends AbstractRepositoryIT {

    @Autowired
    private TestEntityManager entityManager;
    @Autowired
    private TransferRepository transferRepository;
    @Autowired
    private RecurringTransactionRepository recurringRepository;

    private User persistUser(String name) {
        User user = TestFixtures.user();
        user.setName(name);
        return entityManager.persist(user);
    }

    private List<Long> visibleTransferIds(User user) {
        return transferRepository.findVisibleToUser(user.getId()).stream()
                .map(Transfer::getId)
                .toList();
    }

    private List<Long> visibleRecurringIds(User user) {
        return recurringRepository.findVisibleToUser(user.getId()).stream()
                .map(RecurringTransaction::getId)
                .toList();
    }

    private List<Long> activeVisibleRecurringIds(User user) {
        return recurringRepository.findActiveVisibleToUser(user.getId()).stream()
                .map(RecurringTransaction::getId)
                .toList();
    }

    @Test
    @DisplayName("drenagem do editor é visível para dona, editor e leitora; terceira não vê nada")
    void transfers_visibleByEitherSide() {
        User owner = persistUser("Dona");
        User editor = persistUser("Editor");
        User viewer = persistUser("Leitora");
        User outsider = persistUser("Terceira");

        Account shared = entityManager.persist(TestFixtures.account(owner));
        Account editorOwn = entityManager.persist(TestFixtures.account(editor));
        Account ownerOwn = entityManager.persist(TestFixtures.account(owner));
        entityManager.persist(TestFixtures.accountShare(shared, editor, ShareRole.EDITOR));
        entityManager.persist(TestFixtures.accountShare(shared, viewer, ShareRole.VIEWER));

        // A drenagem: editor tira da conjunta para a pessoal dele.
        Transfer drain = entityManager.persist(
                TestFixtures.transfer(editor, shared, editorOwn));
        // Transferência privada da dona, entre contas só dela: não
        // pode vazar para editor nem leitora.
        Transfer ownerPrivate = entityManager.persist(
                TestFixtures.transfer(owner, ownerOwn, shared));
        // E uma entre contas do editor e da dona sem tocar a conjunta
        // não existe aqui de propósito: o que importa é o toque.

        entityManager.flush();
        entityManager.clear();

        // A dona enxerga a drenagem pelo lado da conjunta — é o ponto
        // da fatia — e a transferência privada dela.
        assertThat(visibleTransferIds(owner))
                .containsExactlyInAnyOrder(drain.getId(), ownerPrivate.getId());
        // O editor enxerga a drenagem (os dois lados dele) e a da
        // dona que entra na conjunta.
        assertThat(visibleTransferIds(editor))
                .containsExactlyInAnyOrder(drain.getId(), ownerPrivate.getId());
        // A leitora enxerga as duas pela conjunta.
        assertThat(visibleTransferIds(viewer))
                .containsExactlyInAnyOrder(drain.getId(), ownerPrivate.getId());
        assertThat(visibleTransferIds(outsider)).isEmpty();
    }

    @Test
    @DisplayName("regra da dona é visível e gerável por editor e leitora; terceira não vê")
    void recurring_visibleAndGeneratableByAccountAccess() {
        User owner = persistUser("Dona");
        User editor = persistUser("Editor");
        User viewer = persistUser("Leitora");
        User outsider = persistUser("Terceira");

        Account shared = entityManager.persist(TestFixtures.account(owner));
        Category ownerCategory = entityManager.persist(TestFixtures.category(owner));
        entityManager.persist(TestFixtures.accountShare(shared, editor, ShareRole.EDITOR));
        entityManager.persist(TestFixtures.accountShare(shared, viewer, ShareRole.VIEWER));

        RecurringTransaction ownerRule = entityManager.persist(
                TestFixtures.recurring(owner, shared, ownerCategory));
        RecurringTransaction editorRule = entityManager.persist(
                TestFixtures.recurring(editor, shared, ownerCategory));
        RecurringTransaction pausedRule = TestFixtures.recurring(owner, shared, ownerCategory);
        pausedRule.setActive(false);
        entityManager.persist(pausedRule);

        // Regra privada do editor, na conta só dele.
        Account editorOwn = entityManager.persist(TestFixtures.account(editor));
        Category editorCategory = entityManager.persist(TestFixtures.category(editor));
        RecurringTransaction editorPrivate = entityManager.persist(
                TestFixtures.recurring(editor, editorOwn, editorCategory));

        entityManager.flush();
        entityManager.clear();

        assertThat(visibleRecurringIds(owner)).containsExactlyInAnyOrder(
                ownerRule.getId(), editorRule.getId(), pausedRule.getId());
        assertThat(visibleRecurringIds(editor)).containsExactlyInAnyOrder(
                ownerRule.getId(), editorRule.getId(), pausedRule.getId(),
                editorPrivate.getId());
        assertThat(visibleRecurringIds(viewer)).containsExactlyInAnyOrder(
                ownerRule.getId(), editorRule.getId(), pausedRule.getId());
        assertThat(visibleRecurringIds(outsider)).isEmpty();

        // Geração preguiçosa: a visita da leitora alcança as regras
        // ativas da conjunta (da dona e do editor), mas não a pausada
        // nem a privada do editor.
        assertThat(activeVisibleRecurringIds(viewer)).containsExactlyInAnyOrder(
                ownerRule.getId(), editorRule.getId());
        assertThat(activeVisibleRecurringIds(outsider)).isEmpty();
    }

    @Test
    @DisplayName("desativar regras do ex-convidado só toca as dele naquela conta e elas param de gerar")
    void deactivateGuestRules_onlyHisOnThatAccount() {
        User owner = persistUser("Dona");
        User guest = persistUser("Convidado");

        Account shared = entityManager.persist(TestFixtures.account(owner));
        Category ownerCategory = entityManager.persist(TestFixtures.category(owner));
        entityManager.persist(TestFixtures.accountShare(shared, guest, ShareRole.EDITOR));

        RecurringTransaction guestRule = entityManager.persist(
                TestFixtures.recurring(guest, shared, ownerCategory));
        RecurringTransaction guestPaused = TestFixtures.recurring(guest, shared, ownerCategory);
        guestPaused.setActive(false);
        entityManager.persist(guestPaused);
        RecurringTransaction ownerRule = entityManager.persist(
                TestFixtures.recurring(owner, shared, ownerCategory));

        // Regra do convidado na conta pessoal dele: a limpeza da
        // revogação não pode tocar nela.
        Account guestOwn = entityManager.persist(TestFixtures.account(guest));
        Category guestCategory = entityManager.persist(TestFixtures.category(guest));
        RecurringTransaction guestPrivate = entityManager.persist(
                TestFixtures.recurring(guest, guestOwn, guestCategory));

        entityManager.flush();
        entityManager.clear();

        int deactivated = recurringRepository
                .deactivateByAccountIdAndCreatedById(shared.getId(), guest.getId());
        entityManager.flush();
        entityManager.clear();

        // Só a regra ativa do convidado na conjunta conta; a já
        // pausada não é contada de novo.
        assertThat(deactivated).isEqualTo(1);
        assertThat(recurringRepository.findById(guestRule.getId()))
                .get().extracting(RecurringTransaction::getActive).isEqualTo(false);
        assertThat(recurringRepository.findById(ownerRule.getId()))
                .get().extracting(RecurringTransaction::getActive).isEqualTo(true);
        assertThat(recurringRepository.findById(guestPrivate.getId()))
                .get().extracting(RecurringTransaction::getActive).isEqualTo(true);

        // E a regra desativada não entra mais na geração de ninguém:
        // a visita da dona só alcança a regra dela.
        assertThat(activeVisibleRecurringIds(owner))
                .containsExactly(ownerRule.getId());
    }
}
