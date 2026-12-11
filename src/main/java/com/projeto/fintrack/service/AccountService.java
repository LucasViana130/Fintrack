package com.projeto.fintrack.service;

import com.projeto.fintrack.dto.request.AccountRequest;
import com.projeto.fintrack.dto.response.AccountResponse;
import com.projeto.fintrack.domain.entity.Account;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.exception.BusinessException;
import com.projeto.fintrack.domain.exception.ResourceNotFoundException;
import com.projeto.fintrack.mapper.AccountMapper;
import com.projeto.fintrack.repository.AccountRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class AccountService {

    private final AccountRepository accountRepository;
    private final AccountMapper accountMapper;
    private final UserService userService;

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
        return accountMapper.toResponseWithBalance(saved, balance);
    }

    @Transactional(readOnly = true)
    public List<AccountResponse> listAll() {
        User user = userService.getAuthenticatedUser();

        List<Account> accounts = accountRepository.findByUserIdAndActiveTrue(user.getId());
        if (accounts.isEmpty()) {
            return List.of();
        }

        Map<Long, BigDecimal> balances = accountRepository
                .calculateBalances(accounts.stream().map(Account::getId).toList())
                .stream()
                .collect(Collectors.toMap(
                        row -> (Long) row[0],
                        row -> (BigDecimal) row[1]));

        return accounts.stream()
                .map(account -> accountMapper.toResponseWithBalance(
                        account, balances.getOrDefault(account.getId(), BigDecimal.ZERO)))
                .toList();
    }

    @Transactional(readOnly = true)
    public AccountResponse findById(Long id) {
        User user = userService.getAuthenticatedUser();
        Account account = getAccountOfUser(id, user.getId());
        BigDecimal balance = accountRepository.calculateBalance(id);
        return accountMapper.toResponseWithBalance(account, balance);
    }

    @Transactional
    public AccountResponse update(Long id, AccountRequest request) {
        User user = userService.getAuthenticatedUser();
        Account account = getAccountOfUser(id, user.getId());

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
        return accountMapper.toResponseWithBalance(saved, balance);
    }

    @Transactional
    public void deactivate(Long id) {
        User user = userService.getAuthenticatedUser();
        Account account = getAccountOfUser(id, user.getId());
        account.setActive(false);
        accountRepository.save(account);
    }

    private Account getAccountOfUser(Long accountId, Long userId) {
        return accountRepository.findByIdAndUserId(accountId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Conta", accountId));
    }
}
