package com.projeto.fintrack.repository;

import com.projeto.fintrack.domain.entity.Account;
import com.projeto.fintrack.domain.entity.AccountShare;
import com.projeto.fintrack.domain.entity.AccountShareInvite;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.enums.ShareRole;
import com.projeto.fintrack.support.AbstractRepositoryIT;
import com.projeto.fintrack.support.TestFixtures;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import jakarta.persistence.PersistenceException;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Testes de integração das consultas de acesso do compartilhamento,
 * contra PostgreSQL de verdade (Testcontainers + Flyway).
 *
 * <p>Estas são justamente as consultas que um mock não prova: o
 * predicado de visibilidade com {@code EXISTS}, os {@code JOIN FETCH}
 * da listagem e as constraints da migration V16 (um papel por pessoa
 * na conta; um convite pendente por conta+e-mail, via índice parcial).
 * Um mock retornando lista vazia passaria em todos eles mesmo com a
 * consulta errada — aqui, quem responde é o banco.
 */
class AccountAccessRepositoryIT extends AbstractRepositoryIT {

    @Autowired
    private TestEntityManager entityManager;
    @Autowired
    private AccountRepository accountRepository;
    @Autowired
    private AccountShareRepository accountShareRepository;
    @Autowired
    private AccountShareInviteRepository accountShareInviteRepository;

    private User persistUser(String name) {
        User user = TestFixtures.user();
        user.setName(name);
        return entityManager.persist(user);
    }

    private Account persistAccount(User owner, String name, boolean active) {
        Account account = TestFixtures.account(owner);
        account.setName(name);
        account.setActive(active);
        return entityManager.persist(account);
    }

    private AccountShare persistShare(Account account, User guest, ShareRole role) {
        return entityManager.persist(TestFixtures.accountShare(account, guest, role));
    }

    @Test
    @DisplayName("ids acessíveis juntam contas próprias e compartilhadas ativas, e só elas")
    void findAccessibleAccountIds_ownAndSharedActive_returnsOnlyAccessible() {
        User owner = persistUser("Dona");
        User guest = persistUser("Convidada");
        User outsider = persistUser("Terceira");

        Account ownActive = persistAccount(guest, "Minha conta", true);
        Account ownInactive = persistAccount(guest, "Minha conta antiga", false);
        Account sharedActive = persistAccount(owner, "Conta da casa", true);
        Account sharedInactive = persistAccount(owner, "Conta encerrada", false);
        Account outsiderAccount = persistAccount(outsider, "Conta alheia", true);

        persistShare(sharedActive, guest, ShareRole.EDITOR);
        persistShare(sharedInactive, guest, ShareRole.VIEWER);
        entityManager.flush();
        entityManager.clear();

        List<Long> accessible = accountRepository.findAccessibleAccountIds(guest.getId());

        // Nem a própria inativa, nem a compartilhada desativada pelo
        // dono, nem a conta de terceiro entram na visibilidade.
        assertThat(accessible).containsExactlyInAnyOrder(
                ownActive.getId(), sharedActive.getId());
        assertThat(accessible).doesNotContain(
                ownInactive.getId(), sharedInactive.getId(), outsiderAccount.getId());
    }

    @Test
    @DisplayName("compartilhadas ativas vêm com conta e dono carregados, sem a desativada")
    void findActiveSharedWithUser_activeAndInactive_returnsOnlyActiveWithOwner() {
        User owner = persistUser("Dona da Casa");
        User guest = persistUser("Convidada");
        Account sharedActive = persistAccount(owner, "Conta da casa", true);
        Account sharedInactive = persistAccount(owner, "Conta encerrada", false);
        persistShare(sharedActive, guest, ShareRole.VIEWER);
        persistShare(sharedInactive, guest, ShareRole.EDITOR);
        entityManager.flush();
        // Limpar o contexto garante que conta e dono vêm da consulta
        // (JOIN FETCH), não de objetos já em memória.
        entityManager.clear();

        List<AccountShare> shares = accountShareRepository.findActiveSharedWithUser(guest.getId());

        assertThat(shares).hasSize(1);
        assertThat(shares.get(0).getRole()).isEqualTo(ShareRole.VIEWER);
        assertThat(shares.get(0).getAccount().getName()).isEqualTo("Conta da casa");
        assertThat(shares.get(0).getAccount().getUser().getName()).isEqualTo("Dona da Casa");
    }

    @Test
    @DisplayName("busca do acesso por conta e pessoa encontra o convidado e não o terceiro")
    void findByAccountIdAndUserId_guestAndOutsider_findsOnlyGuest() {
        User owner = persistUser("Dona");
        User guest = persistUser("Convidada");
        User outsider = persistUser("Terceira");
        Account account = persistAccount(owner, "Conta da casa", true);
        persistShare(account, guest, ShareRole.EDITOR);
        entityManager.flush();
        entityManager.clear();

        assertThat(accountShareRepository.findByAccountIdAndUserId(account.getId(), guest.getId()))
                .isPresent()
                .get()
                .extracting(AccountShare::getRole)
                .isEqualTo(ShareRole.EDITOR);
        assertThat(accountShareRepository.findByAccountIdAndUserId(account.getId(), outsider.getId()))
                .isEmpty();
        assertThat(accountShareRepository.existsByAccountId(account.getId())).isTrue();
    }

    @Test
    @DisplayName("contas com convidado são identificadas numa consulta só")
    void findSharedAccountIds_mixedAccounts_returnsOnlyShared() {
        User owner = persistUser("Dona");
        User guest = persistUser("Convidada");
        Account shared = persistAccount(owner, "Conta da casa", true);
        Account notShared = persistAccount(owner, "Conta só minha", true);
        persistShare(shared, guest, ShareRole.VIEWER);
        entityManager.flush();
        entityManager.clear();

        assertThat(accountShareRepository.findSharedAccountIds(
                List.of(shared.getId(), notShared.getId())))
                .containsExactly(shared.getId());
    }

    @Test
    @DisplayName("mesma pessoa não tem dois papéis na mesma conta")
    void accountShares_duplicateGuestOnSameAccount_violatesUniqueConstraint() {
        User owner = persistUser("Dona");
        User guest = persistUser("Convidada");
        Account account = persistAccount(owner, "Conta da casa", true);
        persistShare(account, guest, ShareRole.VIEWER);
        entityManager.flush();

        // O id é IDENTITY, então o persist já executa o INSERT na hora
        // para o banco gerar o id — a violação acontece no persist, não
        // num flush posterior. Por isso os dois ficam dentro da asserção.
        assertThatThrownBy(() -> {
            persistShare(account, guest, ShareRole.EDITOR);
            entityManager.flush();
        }).isInstanceOf(PersistenceException.class);
    }

    @Test
    @DisplayName("trocar o papel atualiza a mesma linha e carimba updated_at")
    void accountShares_roleChange_updatesSameRow() {
        User owner = persistUser("Dona");
        User guest = persistUser("Convidada");
        Account account = persistAccount(owner, "Conta da casa", true);
        AccountShare share = persistShare(account, guest, ShareRole.VIEWER);
        entityManager.flush();
        assertThat(share.getCreatedAt()).isNotNull();
        assertThat(share.getUpdatedAt()).isNotNull();

        share.setRole(ShareRole.EDITOR);
        entityManager.flush();
        entityManager.clear();

        AccountShare reloaded = accountShareRepository
                .findByAccountIdAndUserId(account.getId(), guest.getId())
                .orElseThrow();
        assertThat(reloaded.getId()).isEqualTo(share.getId());
        assertThat(reloaded.getRole()).isEqualTo(ShareRole.EDITOR);
        assertThat(reloaded.getUpdatedAt()).isNotNull();
    }

    @Test
    @DisplayName("segundo convite pendente para o mesmo e-mail na mesma conta é recusado")
    void accountShareInvites_duplicatePending_violatesPartialUniqueIndex() {
        User owner = persistUser("Dona");
        Account account = persistAccount(owner, "Conta da casa", true);
        entityManager.persist(TestFixtures.accountShareInvite(
                account, owner, "convidada@teste.example.com", ShareRole.VIEWER));
        entityManager.flush();

        AccountShareInvite duplicate = TestFixtures.accountShareInvite(
                account, owner, "convidada@teste.example.com", ShareRole.EDITOR);
        duplicate.setTokenHash("b".repeat(64));

        // Mesmo motivo do teste acima: id IDENTITY faz o persist
        // inserir na hora, então é ele que o índice parcial recusa.
        assertThatThrownBy(() -> {
            entityManager.persist(duplicate);
            entityManager.flush();
        }).isInstanceOf(PersistenceException.class);
    }

    @Test
    @DisplayName("convite encerrado não bloqueia convite novo para o mesmo e-mail")
    void accountShareInvites_afterRevoked_allowsNewPending() {
        User owner = persistUser("Dona");
        Account account = persistAccount(owner, "Conta da casa", true);
        AccountShareInvite revoked = TestFixtures.accountShareInvite(
                account, owner, "convidada@teste.example.com", ShareRole.VIEWER);
        revoked.setRevokedAt(LocalDateTime.of(2026, 3, 11, 12, 0));
        entityManager.persist(revoked);
        entityManager.flush();

        // O índice é parcial: só enxerga pendentes. O revogado fica
        // como histórico e o convite novo entra.
        AccountShareInvite fresh = TestFixtures.accountShareInvite(
                account, owner, "convidada@teste.example.com", ShareRole.EDITOR);
        fresh.setTokenHash("c".repeat(64));
        entityManager.persist(fresh);
        entityManager.flush();
        entityManager.clear();

        assertThat(accountShareInviteRepository.findByTokenHash("c".repeat(64)))
                .isPresent()
                .get()
                .extracting(AccountShareInvite::getRole)
                .isEqualTo(ShareRole.EDITOR);
    }
}
