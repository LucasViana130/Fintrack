package com.projeto.fintrack.service;

import com.projeto.fintrack.domain.entity.Account;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.enums.AccountRole;
import com.projeto.fintrack.domain.exception.ForbiddenException;
import com.projeto.fintrack.domain.exception.ResourceNotFoundException;
import com.projeto.fintrack.repository.AccountRepository;
import com.projeto.fintrack.repository.AccountShareRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Quem pode fazer o quê numa conta — num lugar só.
 *
 * <p>Antes do compartilhamento, posse era validada espalhada pelos
 * services com consultas do tipo {@code findByIdAndUserId}: achou, é
 * do usuário; não achou, 404. Com conta compartilhada, "é do usuário"
 * vira três respostas possíveis (dono, editor, leitor) mais a quarta,
 * sem acesso. Se cada service resolvesse isso do seu jeito, a regra
 * divergiria entre módulos — e autorização divergente é vazamento.
 * Por isso todo o resto pergunta aqui, em vez de espalhar {@code if}.
 *
 * <p>A distinção que este serviço garante:
 * <ul>
 *   <li><b>Sem acesso</b> (terceiro, ou conta inexistente): 404, como
 *   sempre foi no projeto. A existência da conta não vaza.</li>
 *   <li><b>Com acesso, mas papel insuficiente</b> (leitor tentando
 *   renomear, editor tentando desativar): 403. A pessoa já sabe que a
 *   conta existe; fingir que ela sumiu só confundiria a tela.</li>
 * </ul>
 *
 * <p>O papel é consultado no banco a cada chamada e nunca entra no
 * JWT: revogar um acesso vale já na requisição seguinte, sem esperar
 * o token expirar.
 */
@Service
@RequiredArgsConstructor
public class AccountAccessService {

    private final AccountRepository accountRepository;
    private final AccountShareRepository accountShareRepository;

    /** Conta junto do papel efetivo de quem pediu acesso a ela. */
    public record AccountAccess(Account account, AccountRole role) {}

    /**
     * Exige pelo menos {@code minRole} na conta e devolve a conta com
     * o papel efetivo da pessoa.
     *
     * @throws ResourceNotFoundException se a conta não existe ou a
     *         pessoa não tem acesso nenhum a ela (os dois casos são
     *         indistinguíveis de propósito)
     * @throws ForbiddenException se a pessoa tem acesso, mas o papel
     *         dela é menor que {@code minRole}
     */
    @Transactional(readOnly = true)
    public AccountAccess requireAccess(Long accountId, User user, AccountRole minRole) {
        Account account = accountRepository.findByIdWithOwner(accountId)
                .orElseThrow(() -> new ResourceNotFoundException("Conta", accountId));

        AccountRole role = effectiveRole(account, user);
        if (role == null) {
            throw new ResourceNotFoundException("Conta", accountId);
        }
        if (!role.atLeast(minRole)) {
            throw new ForbiddenException(minRole == AccountRole.OWNER
                    ? "Somente o dono da conta pode realizar esta ação."
                    : "Você não tem permissão para realizar esta ação nesta conta.");
        }
        return new AccountAccess(account, role);
    }

    /**
     * Exige ser o dono da conta. É o atalho para as ações que nem o
     * editor pode: renomear, desativar, convidar e revogar.
     */
    @Transactional(readOnly = true)
    public AccountAccess requireOwner(Long accountId, User user) {
        return requireAccess(accountId, user, AccountRole.OWNER);
    }

    /**
     * Papel efetivo da pessoa numa conta já carregada, ou {@code null}
     * se ela não tem acesso a ela — sem lançar exceção.
     *
     * <p>É a pergunta de quem já tem o lançamento em mãos e precisa
     * decidir entre 404 e 403, ou mascarar um lado da transferência:
     * {@link #requireAccess} responderia 404 da conta, mas quem já
     * enxerga a transferência por um dos lados sabe que ela existe, e
     * para essa pessoa a resposta honesta é 403.
     */
    @Transactional(readOnly = true)
    public AccountRole roleIn(Account account, User user) {
        return effectiveRole(account, user);
    }

    /**
     * Papel efetivo da pessoa na conta, ou {@code null} se ela não tem
     * acesso nenhum.
     *
     * <p>Conta desativada pelo dono some para os convidados — para
     * eles, desativar encerra o compartilhamento na prática —, mas o
     * dono continua enxergando a própria conta inativa, como já era
     * antes do compartilhamento.
     */
    private AccountRole effectiveRole(Account account, User user) {
        if (account.getUser().getId().equals(user.getId())) {
            return AccountRole.OWNER;
        }
        if (!Boolean.TRUE.equals(account.getActive())) {
            return null;
        }
        return accountShareRepository.findByAccountIdAndUserId(account.getId(), user.getId())
                .map(share -> AccountRole.fromShareRole(share.getRole()))
                .orElse(null);
    }

    /**
     * Contas ativas que a pessoa enxerga, com o papel dela em cada
     * uma: primeiro as próprias, depois as compartilhadas com ela.
     * As próprias vêm primeiro para a conta pré-selecionada nos
     * seletores da tela continuar sendo uma conta da própria pessoa.
     */
    @Transactional(readOnly = true)
    public List<AccountAccess> listAccessible(User user) {
        List<AccountAccess> accessible = new ArrayList<>();
        accountRepository.findByUserIdAndActiveTrue(user.getId())
                .forEach(account -> accessible.add(new AccountAccess(account, AccountRole.OWNER)));
        accountShareRepository.findActiveSharedWithUser(user.getId())
                .forEach(share -> accessible.add(new AccountAccess(
                        share.getAccount(), AccountRole.fromShareRole(share.getRole()))));
        return accessible;
    }

    /**
     * Papel da pessoa em cada conta ativa que ela enxerga, por id da
     * conta. As listagens usam este mapa para montar o papel de cada
     * linha sem uma consulta de acesso por lançamento. Conta própria
     * inativa não entra (só ativas), mas os lançamentos dela continuam
     * visíveis para o dono — quem monta a linha resolve o dono direto.
     */
    @Transactional(readOnly = true)
    public Map<Long, AccountRole> rolesByAccountId(User user) {
        return listAccessible(user).stream()
                .collect(Collectors.toMap(
                        access -> access.account().getId(),
                        AccountAccess::role));
    }

    /**
     * Ids das contas ativas que a pessoa enxerga (próprias ou
     * compartilhadas com ela). É a base de visibilidade das listagens
     * e agregações das próximas fatias.
     */
    @Transactional(readOnly = true)
    public List<Long> accessibleAccountIds(User user) {
        return accountRepository.findAccessibleAccountIds(user.getId());
    }

    /** A conta tem pelo menos um convidado? */
    @Transactional(readOnly = true)
    public boolean isShared(Long accountId) {
        return accountShareRepository.existsByAccountId(accountId);
    }

    /**
     * Dentre as contas dadas, quais têm pelo menos um convidado —
     * numa consulta só, para a listagem não fazer um {@code exists}
     * por conta ao montar o campo {@code shared} de cada resposta.
     */
    @Transactional(readOnly = true)
    public Set<Long> sharedAccountIds(Collection<Long> accountIds) {
        if (accountIds.isEmpty()) {
            return Set.of();
        }
        return Set.copyOf(accountShareRepository.findSharedAccountIds(accountIds));
    }
}
