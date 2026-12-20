package com.projeto.fintrack.service;

import com.projeto.fintrack.domain.entity.Account;
import com.projeto.fintrack.domain.entity.Transfer;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.enums.AccountRole;
import com.projeto.fintrack.domain.exception.BusinessException;
import com.projeto.fintrack.domain.exception.ForbiddenException;
import com.projeto.fintrack.domain.exception.ResourceNotFoundException;
import com.projeto.fintrack.dto.request.TransferRequest;
import com.projeto.fintrack.dto.response.TransferResponse;
import com.projeto.fintrack.mapper.TransferMapper;
import com.projeto.fintrack.repository.TransferRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

/**
 * Transferências, com a autorização do compartilhamento.
 *
 * <p>Transferência é o lançamento com dois lados, e cada lado pode
 * ter dono e permissões diferentes. As regras que fecham o vazamento:
 * <ul>
 *   <li><b>Visível pelos dois lados:</b> listagem e detalhe mostram a
 *   transferência para quem tem acesso a qualquer um dos lados. O
 *   editor transferir da conta conjunta para a conta pessoal dele é
 *   permitido — é um app de registro, não um banco —, mas é
 *   <b>visível para o dono</b> da conjunta, com o lado que ele não
 *   enxerga mascarado como "Conta externa". O que não pode é ser
 *   invisível, como era quando a listagem filtrava pelo autor.</li>
 *   <li><b>Escrever exige editor nos dois lados</b> (dono conta como
 *   editor das próprias contas), tanto nos lados atuais quanto nos
 *   novos, ao editar. Leitor de um dos lados recebe 403; terceiro,
 *   que não enxerga lado nenhum, recebe 404.</li>
 *   <li><b>Os dois lados precisam estar ativos</b>, como já era na
 *   transação comum. Antes desta fatia a transferência não checava
 *   {@code active} e dava para movimentar conta desativada.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class TransferService {

    private final TransferRepository transferRepository;
    private final AccountAccessService accountAccessService;
    private final TransferMapper transferMapper;
    private final UserService userService;

    @Transactional
    public TransferResponse create(TransferRequest request) {
        User user = userService.getAuthenticatedUser();
        AccountAccessService.AccountAccess from =
                requireWritableAccount(request.fromAccountId(), user);
        AccountAccessService.AccountAccess to =
                requireWritableAccount(request.toAccountId(), user);
        validateDifferentAccounts(request);

        Transfer transfer = Transfer.builder()
                .createdBy(user)
                .fromAccount(from.account())
                .toAccount(to.account())
                .amount(request.amount())
                .description(request.description())
                .date(request.date())
                .build();

        return transferMapper.toResponse(
                transferRepository.save(transfer), from.role(), to.role());
    }

    @Transactional(readOnly = true)
    public List<TransferResponse> listAll() {
        User user = userService.getAuthenticatedUser();
        // Papel da pessoa em cada conta visível, para cada linha saber
        // o papel nos dois lados (e mascarar o lado sem acesso) sem
        // uma consulta de acesso por transferência.
        Map<Long, AccountRole> roles = accountAccessService.rolesByAccountId(user);
        return transferRepository.findVisibleToUser(user.getId())
                .stream()
                .map(transfer -> transferMapper.toResponse(transfer,
                        roleIn(transfer.getFromAccount(), user, roles),
                        roleIn(transfer.getToAccount(), user, roles)))
                .toList();
    }

    @Transactional(readOnly = true)
    public TransferResponse findById(Long id) {
        User user = userService.getAuthenticatedUser();
        Transfer transfer = getTransfer(id);
        AccountRole fromRole = accountAccessService.roleIn(transfer.getFromAccount(), user);
        AccountRole toRole = accountAccessService.roleIn(transfer.getToAccount(), user);
        if (fromRole == null && toRole == null) {
            // Sem acesso a nenhum dos lados, a transferência não
            // existe para essa pessoa — mesmo 404 de id inexistente.
            throw new ResourceNotFoundException("Transferência", id);
        }
        return transferMapper.toResponse(transfer, fromRole, toRole);
    }

    @Transactional
    public TransferResponse update(Long id, TransferRequest request) {
        User user = userService.getAuthenticatedUser();
        Transfer transfer = getTransfer(id);
        // Editor nos lados de hoje e nos lados novos: sem a primeira
        // metade, o editor reescreveria uma transferência que toca a
        // conta privada do dono; sem a segunda, moveria o dinheiro
        // para uma conta onde ele é só leitor (ou nem tem acesso).
        requireEditorOnBothSides(transfer, user);
        AccountAccessService.AccountAccess from =
                requireWritableAccount(request.fromAccountId(), user);
        AccountAccessService.AccountAccess to =
                requireWritableAccount(request.toAccountId(), user);
        validateDifferentAccounts(request);

        transfer.setFromAccount(from.account());
        transfer.setToAccount(to.account());
        transfer.setAmount(request.amount());
        transfer.setDescription(request.description());
        transfer.setDate(request.date());

        return transferMapper.toResponse(
                transferRepository.save(transfer), from.role(), to.role());
    }

    @Transactional
    public void delete(Long id) {
        User user = userService.getAuthenticatedUser();
        Transfer transfer = getTransfer(id);
        requireEditorOnBothSides(transfer, user);
        // Excluir a transferência desfaz o efeito nos saldos sozinho:
        // o saldo é calculado a partir dos registros, não guardado.
        transferRepository.delete(transfer);
    }

    /**
     * Exige editor nos dois lados atuais da transferência.
     *
     * <p>Quem não enxerga lado nenhum recebe o 404 da transferência
     * (não vaza existência). Quem enxerga pelo menos um lado, mas não
     * é editor nos dois — leitor da conjunta, ou editor da conjunta
     * sem acesso à conta pessoal do outro — recebe 403: ele já sabe
     * que a transferência existe.
     */
    private void requireEditorOnBothSides(Transfer transfer, User user) {
        AccountRole fromRole = accountAccessService.roleIn(transfer.getFromAccount(), user);
        AccountRole toRole = accountAccessService.roleIn(transfer.getToAccount(), user);
        if (fromRole == null && toRole == null) {
            throw new ResourceNotFoundException("Transferência", transfer.getId());
        }
        if (!isEditor(fromRole) || !isEditor(toRole)) {
            throw new ForbiddenException(
                    "Você não tem permissão para realizar esta ação nesta conta.");
        }
    }

    private boolean isEditor(AccountRole role) {
        return role != null && role.atLeast(AccountRole.EDITOR);
    }

    /**
     * Conta onde a pessoa pode movimentar: dono ou editor, e ativa.
     * Terceiro recebe 404 (a conta não vaza), leitor recebe 403 e
     * conta própria inativa é o erro de negócio — para convidado,
     * conta desativada nem aparece (404 do serviço de acesso), então
     * o erro de inativa só alcança o dono.
     */
    private AccountAccessService.AccountAccess requireWritableAccount(Long accountId, User user) {
        AccountAccessService.AccountAccess access =
                accountAccessService.requireAccess(accountId, user, AccountRole.EDITOR);
        if (!Boolean.TRUE.equals(access.account().getActive())) {
            throw new BusinessException("A conta selecionada está inativa.");
        }
        return access;
    }

    private Transfer getTransfer(Long id) {
        return transferRepository.findByIdWithDetails(id)
                .orElseThrow(() -> new ResourceNotFoundException("Transferência", id));
    }

    // Papel num lado para a listagem: mapa das contas acessíveis
    // ativas, com dono resolvido direto (cobre a conta própria
    // inativa, que não está no mapa). Lado sem papel é o lado
    // mascarado na resposta.
    private AccountRole roleIn(Account account, User user, Map<Long, AccountRole> roles) {
        if (account.getUser().getId().equals(user.getId())) {
            return AccountRole.OWNER;
        }
        return roles.get(account.getId());
    }

    private void validateDifferentAccounts(TransferRequest request) {
        if (request.fromAccountId().equals(request.toAccountId())) {
            throw new BusinessException("A conta de destino deve ser diferente da conta de origem.");
        }
    }
}
