package com.projeto.fintrack.repository;

import com.projeto.fintrack.domain.entity.Account;
import com.projeto.fintrack.domain.entity.AccountShareInvite;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.enums.ShareRole;
import com.projeto.fintrack.support.AbstractRepositoryIT;
import com.projeto.fintrack.support.TestFixtures;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Testes de integração das consultas de convite, contra PostgreSQL
 * de verdade (Testcontainers + Flyway).
 *
 * <p>O que um mock não prova aqui: a lista de pendentes por e-mail
 * (válido, conta ativa, com conta e quem convidou carregados), as
 * contagens dos tetos e os UPDATEs em massa que invalidam convites
 * na desativação da conta e na revogação/saída do convidado.
 */
class AccountShareInviteRepositoryIT extends AbstractRepositoryIT {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 23, 12, 0);

    @Autowired
    private TestEntityManager entityManager;
    @Autowired
    private AccountShareInviteRepository inviteRepository;
    @Autowired
    private AccountShareRepository shareRepository;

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

    private AccountShareInvite persistInvite(Account account, User invitedBy,
                                             String email, LocalDateTime expiresAt) {
        AccountShareInvite invite = TestFixtures.accountShareInvite(
                account, invitedBy, email, ShareRole.VIEWER);
        // Hash único por convite, no formato da coluna (64 hex).
        invite.setTokenHash(java.util.UUID.randomUUID().toString()
                .replace("-", "").repeat(2));
        invite.setExpiresAt(expiresAt);
        invite.setCreatedAt(NOW.minusHours(1));
        return entityManager.persist(invite);
    }

    @Test
    @DisplayName("pendentes por e-mail: só válidos, de conta ativa, com conta e convidante")
    void findPendingForEmail_onlyValidActive() {
        User owner = persistUser("Dona");
        Account active = persistAccount(owner, "Conta da casa", true);
        Account inactive = persistAccount(owner, "Conta encerrada", false);
        Account other = persistAccount(owner, "Outra conta", true);

        persistInvite(active, owner, "maria@teste.example.com", NOW.plusDays(3));
        persistInvite(inactive, owner, "maria@teste.example.com", NOW.plusDays(3));
        persistInvite(other, owner, "maria@teste.example.com", NOW.minusDays(1));
        AccountShareInvite accepted = persistInvite(
                persistAccount(owner, "Terceira conta", true), owner,
                "maria@teste.example.com", NOW.plusDays(3));
        accepted.setAcceptedAt(NOW);
        persistInvite(active, owner, "joao@teste.example.com", NOW.plusDays(3));
        entityManager.flush();
        entityManager.clear();

        List<AccountShareInvite> pending = inviteRepository.findPendingForEmail(
                "maria@teste.example.com", NOW);

        assertThat(pending).hasSize(1);
        assertThat(pending.get(0).getAccount().getName()).isEqualTo("Conta da casa");
        assertThat(pending.get(0).getInvitedBy().getName()).isEqualTo("Dona");
    }

    @Test
    @DisplayName("contagens dos tetos: pendentes da conta e convites do dono no dia")
    void counts_forCaps() {
        User owner = persistUser("Dona");
        Account account = persistAccount(owner, "Conta da casa", true);
        persistInvite(account, owner, "maria@teste.example.com", NOW.plusDays(3));
        persistInvite(account, owner, "joao@teste.example.com", NOW.plusDays(3));
        entityManager.flush();
        entityManager.clear();

        assertThat(inviteRepository
                .countByAccountIdAndAcceptedAtIsNullAndRevokedAtIsNull(account.getId()))
                .isEqualTo(2);
        assertThat(inviteRepository
                .countByInvitedByIdAndCreatedAtAfter(owner.getId(), NOW.minusDays(1)))
                .isEqualTo(2);
        assertThat(shareRepository.countByAccountId(account.getId())).isZero();
    }

    @Test
    @DisplayName("invalidar pendentes da conta e por e-mail mexe só nos pendentes certos")
    void revokePending_bulkUpdates() {
        User owner = persistUser("Dona");
        Account account = persistAccount(owner, "Conta da casa", true);
        Account other = persistAccount(owner, "Outra conta", true);
        AccountShareInvite maria = persistInvite(
                account, owner, "maria@teste.example.com", NOW.plusDays(3));
        AccountShareInvite joao = persistInvite(
                account, owner, "joao@teste.example.com", NOW.plusDays(3));
        AccountShareInvite mariaOther = persistInvite(
                other, owner, "maria@teste.example.com", NOW.plusDays(3));
        entityManager.flush();
        entityManager.clear();

        int byEmail = inviteRepository.revokePendingForAccountAndEmail(
                account.getId(), "maria@teste.example.com", NOW);
        assertThat(byEmail).isEqualTo(1);

        int byAccount = inviteRepository.revokePendingForAccount(account.getId(), NOW);
        assertThat(byAccount).isEqualTo(1);

        entityManager.clear();
        assertThat(inviteRepository.findById(maria.getId()).orElseThrow().getRevokedAt())
                .isEqualTo(NOW);
        assertThat(inviteRepository.findById(joao.getId()).orElseThrow().getRevokedAt())
                .isEqualTo(NOW);
        // A outra conta não é tocada.
        assertThat(inviteRepository.findById(mariaOther.getId()).orElseThrow().getRevokedAt())
                .isNull();
    }
}
