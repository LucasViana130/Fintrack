package com.projeto.fintrack.service;

import com.projeto.fintrack.domain.entity.Account;
import com.projeto.fintrack.domain.entity.Transfer;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.exception.BusinessException;
import com.projeto.fintrack.domain.exception.ResourceNotFoundException;
import com.projeto.fintrack.dto.request.TransferRequest;
import com.projeto.fintrack.dto.response.TransferResponse;
import com.projeto.fintrack.mapper.TransferMapper;
import com.projeto.fintrack.repository.AccountRepository;
import com.projeto.fintrack.repository.TransferRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class TransferService {

    private final TransferRepository transferRepository;
    private final AccountRepository accountRepository;
    private final TransferMapper transferMapper;
    private final UserService userService;

    @Transactional
    public TransferResponse create(TransferRequest request) {
        User user = userService.getAuthenticatedUser();
        Account from = getAccountOfUser(request.fromAccountId(), user.getId());
        Account to = getAccountOfUser(request.toAccountId(), user.getId());
        validateDifferentAccounts(request);

        Transfer transfer = Transfer.builder()
                .createdBy(user)
                .fromAccount(from)
                .toAccount(to)
                .amount(request.amount())
                .description(request.description())
                .date(request.date())
                .build();

        return transferMapper.toResponse(transferRepository.save(transfer));
    }

    @Transactional(readOnly = true)
    public List<TransferResponse> listAll() {
        User user = userService.getAuthenticatedUser();
        return transferRepository.findByCreatedByIdOrderByDateDescIdDesc(user.getId())
                .stream()
                .map(transferMapper::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public TransferResponse findById(Long id) {
        User user = userService.getAuthenticatedUser();
        return transferMapper.toResponse(getTransferOfUser(id, user.getId()));
    }

    @Transactional
    public TransferResponse update(Long id, TransferRequest request) {
        User user = userService.getAuthenticatedUser();
        Transfer transfer = getTransferOfUser(id, user.getId());
        Account from = getAccountOfUser(request.fromAccountId(), user.getId());
        Account to = getAccountOfUser(request.toAccountId(), user.getId());
        validateDifferentAccounts(request);

        transfer.setFromAccount(from);
        transfer.setToAccount(to);
        transfer.setAmount(request.amount());
        transfer.setDescription(request.description());
        transfer.setDate(request.date());

        return transferMapper.toResponse(transferRepository.save(transfer));
    }

    @Transactional
    public void delete(Long id) {
        User user = userService.getAuthenticatedUser();
        // Excluir a transferência desfaz o efeito nos saldos sozinho:
        // o saldo é calculado a partir dos registros, não guardado.
        transferRepository.delete(getTransferOfUser(id, user.getId()));
    }

    private void validateDifferentAccounts(TransferRequest request) {
        if (request.fromAccountId().equals(request.toAccountId())) {
            throw new BusinessException("A conta de destino deve ser diferente da conta de origem.");
        }
    }

    private Transfer getTransferOfUser(Long transferId, Long userId) {
        return transferRepository.findByIdAndCreatedById(transferId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Transferência", transferId));
    }

    private Account getAccountOfUser(Long accountId, Long userId) {
        // Conta de outro usuário responde como "não encontrada", igual
        // ao restante da API: não revelamos que ela existe.
        return accountRepository.findByIdAndUserId(accountId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Conta", accountId));
    }
}
