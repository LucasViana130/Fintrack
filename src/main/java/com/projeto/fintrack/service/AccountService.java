package com.projeto.fintrack.service;

import com.projeto.fintrack.dto.request.AccountRequest;
import com.projeto.fintrack.dto.response.AccountResponse;
import com.projeto.fintrack.domain.entity.Account;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.enums.AccountRole;
import com.projeto.fintrack.domain.exception.BusinessException;
import com.projeto.fintrack.mapper.AccountMapper;
import com.projeto.fintrack.repository.AccountRepository;
import com.projeto.fintrack.repository.AccountShareInviteRepository;
import com.projeto.fintrack.service.AccountAccessService.AccountAccess;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Contas financeiras: criar, listar, detalhar, renomear e desativar.
 *
 * <p>Desde o compartilhamento, "minhas contas" inclui as contas de
 * outras pessoas em que fui convidado. Quem decide o que cada um pode
 * é o {@link AccountAccessService}: aqui só declaramos o papel mínimo
 * de cada operação — leitura para qualquer papel, renomear e
 * desativar só para o dono. Terceiro recebe 404 e convidado sem papel
 * suficiente recebe 403, sem este service precisar saber a diferença.
 */
@Service
@RequiredArgsConstructor
public class AccountService {

    private final AccountRepository accountRepository;
    private final AccountMapper accountMapper;
    private final UserService userService;
    private final AccountAccessService accountAccessService;
    private final AccountShareInviteRepository inviteRepository;
    private final Clock clock;

    @Transactional
    public AccountResponse create(AccountRequest request) {
        User user = userService.getAuthenticatedUser();

        if (accountRepository.existsByNameAndUserIdAndActiveTrue(request.name(), user.getId())) {
            throw new BusinessException("Você já possui uma conta ativa com este nome.");
        }

        Account account = Account.builder()
                .user(user)
                .name(request.name())
                .type(request.type())
                .description(request.description())
                .active(true)
                .build();

        Account saved = accountRepository.save(account);
        BigDecimal balance = accountRepository.calculateBalance(saved.getId());
        // Conta recém-criada: quem criou é o dono e ainda não há
        // convidado nenhum nela.
        return accountMapper.toResponseWithBalance(saved, balance, AccountRole.OWNER, false);
    }

    @Transactional(readOnly = true)
    public List<AccountResponse> listAll() {
        User user = userService.getAuthenticatedUser();

        // Próprias e compartilhadas comigo, cada uma com meu papel.
        List<AccountAccess> accessible = accountAccessService.listAccessible(user);
        if (accessible.isEmpty()) {
            return List.of();
        }

        List<Long> accountIds = accessible.stream()
                .map(access -> access.account().getId())
                .toList();

        // Saldos e marca de compartilhada em uma consulta agrupada
        // cada — nada de uma ida ao banco por conta da lista.
        Map<Long, BigDecimal> balances = accountRepository
                .calculateBalances(accountIds)
                .stream()
                .collect(Collectors.toMap(
                        row -> (Long) row[0],
                        row -> (BigDecimal) row[1]));
        Set<Long> sharedIds = accountAccessService.sharedAccountIds(accountIds);

        return accessible.stream()
                .map(access -> accountMapper.toResponseWithBalance(
                        access.account(),
                        balances.getOrDefault(access.account().getId(), BigDecimal.ZERO),
                        access.role(),
                        sharedIds.contains(access.account().getId())))
                .toList();
    }

    @Transactional(readOnly = true)
    public AccountResponse findById(Long id) {
        User user = userService.getAuthenticatedUser();
        // Qualquer papel lê: dono, editor e leitor. Terceiro, 404.
        AccountAccess access = accountAccessService.requireAccess(id, user, AccountRole.VIEWER);
        BigDecimal balance = accountRepository.calculateBalance(id);
        return accountMapper.toResponseWithBalance(
                access.account(), balance, access.role(),
                accountAccessService.isShared(id));
    }

    @Transactional
    public AccountResponse update(Long id, AccountRequest request) {
        User user = userService.getAuthenticatedUser();
        // Renomear é do dono: editor/leitor recebem 403, terceiro 404.
        Account account = accountAccessService.requireOwner(id, user).account();

        if (request.type() != null && request.type() != account.getType()) {
            throw new BusinessException("O tipo não pode ser alterado após a criação.");
        }

        boolean nameChanged = !account.getName().equalsIgnoreCase(request.name());
        if (nameChanged && accountRepository.existsByNameAndUserIdAndActiveTrue(request.name(), user.getId())) {
            throw new BusinessException("Você já possui uma conta ativa com este nome.");
        }

        account.setName(request.name());
        account.setDescription(request.description());

        Account saved = accountRepository.save(account);
        BigDecimal balance = accountRepository.calculateBalance(saved.getId());
        return accountMapper.toResponseWithBalance(
                saved, balance, AccountRole.OWNER, accountAccessService.isShared(id));
    }

    @Transactional
    public void deactivate(Long id) {
        User user = userService.getAuthenticatedUser();
        // Desativar também é só do dono — e, para os convidados, a
        // conta inativa some da lista e do detalhe.
        Account account = accountAccessService.requireOwner(id, user).account();
        account.setActive(false);
        accountRepository.save(account);
        // Desativar encerra o compartilhamento na prática: além de a
        // conta sumir para os convidados, os convites pendentes dela
        // são invalidados — nenhum link antigo pode abrir uma conta
        // que o dono fechou.
        inviteRepository.revokePendingForAccount(id, LocalDateTime.now(clock));
    }
}
