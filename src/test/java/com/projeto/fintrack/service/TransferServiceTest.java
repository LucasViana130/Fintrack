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
import com.projeto.fintrack.support.TestFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Testes unitários do {@link TransferService} (repositórios, acesso e
 * mapper mockados; o mascaramento em si é provado no
 * TransferMapperTest, aqui provamos quais papéis chegam a ele).
 *
 * <p>A matriz da fatia: transferência é visível para quem tem acesso
 * a qualquer um dos lados — inclusive a drenagem do editor da conta
 * conjunta para a pessoal dele, que o dono precisa enxergar —, mas
 * criar/editar/excluir exige editor nos dois lados. Leitor recebe
 * 403, terceiro (sem acesso a lado nenhum) recebe 404, e os dois
 * lados precisam estar ativos.
 */
@ExtendWith(MockitoExtension.class)
class TransferServiceTest {

    @Mock
    private TransferRepository transferRepository;
    @Mock
    private AccountAccessService accountAccessService;
    @Mock
    private TransferMapper transferMapper;
    @Mock
    private UserService userService;

    @InjectMocks
    private TransferService service;

    private User owner;
    private User editor;
    private User viewer;
    private User outsider;
    private Account shared;
    private Account ownerPersonal;
    private Account editorPersonal;

    @BeforeEach
    void setUp() {
        owner = TestFixtures.user(1L);
        owner.setName("Dona");
        editor = TestFixtures.user(2L);
        editor.setName("Editor");
        viewer = TestFixtures.user(3L);
        outsider = TestFixtures.user(4L);
        shared = TestFixtures.account(10L, owner);
        shared.setName("Conjunta");
        ownerPersonal = TestFixtures.account(11L, owner);
        ownerPersonal.setName("Poupança da Dona");
        editorPersonal = TestFixtures.account(12L, editor);
        editorPersonal.setName("Pessoal do Editor");
    }

    private void authenticate(User user) {
        given(userService.getAuthenticatedUser()).willReturn(user);
    }

    private void givenWritable(Account account, User user, AccountRole role) {
        given(accountAccessService.requireAccess(account.getId(), user, AccountRole.EDITOR))
                .willReturn(new AccountAccessService.AccountAccess(account, role));
    }

    private TransferResponse response(Long id) {
        return new TransferResponse(id, 10L, "Conjunta", 11L, "Poupança da Dona",
                new BigDecimal("200.00"), "Reserva do mês", TestFixtures.DEFAULT_DATE,
                "Dona", AccountRole.OWNER, AccountRole.OWNER);
    }

    // ---------- create ----------

    @Test
    @DisplayName("cria a transferência entre contas do usuário")
    void create_validRequest_savesTransfer() {
        authenticate(owner);
        Transfer saved = TestFixtures.transfer(owner, shared, ownerPersonal);
        saved.setId(100L);
        givenWritable(shared, owner, AccountRole.OWNER);
        givenWritable(ownerPersonal, owner, AccountRole.OWNER);
        given(transferRepository.save(any(Transfer.class))).willReturn(saved);
        given(transferMapper.toResponse(saved, AccountRole.OWNER, AccountRole.OWNER))
                .willReturn(response(100L));

        TransferResponse result = service.create(TestFixtures.transferRequest(10L, 11L));

        assertThat(result).isEqualTo(response(100L));
        ArgumentCaptor<Transfer> captor = ArgumentCaptor.forClass(Transfer.class);
        verify(transferRepository).save(captor.capture());
        Transfer persisted = captor.getValue();
        assertThat(persisted.getCreatedBy()).isEqualTo(owner);
        assertThat(persisted.getFromAccount()).isEqualTo(shared);
        assertThat(persisted.getToAccount()).isEqualTo(ownerPersonal);
        assertThat(persisted.getAmount()).isEqualByComparingTo("200.00");
        assertThat(persisted.getDate()).isEqualTo(TestFixtures.DEFAULT_DATE);
    }

    @Test
    @DisplayName("editor transfere da conjunta para a pessoal dele (editor nos dois lados)")
    void create_editorDrainsSharedToOwnAccount_savesTransfer() {
        authenticate(editor);
        Transfer saved = TestFixtures.transfer(editor, shared, editorPersonal);
        saved.setId(100L);
        givenWritable(shared, editor, AccountRole.EDITOR);
        givenWritable(editorPersonal, editor, AccountRole.OWNER);
        given(transferRepository.save(any(Transfer.class))).willReturn(saved);
        given(transferMapper.toResponse(saved, AccountRole.EDITOR, AccountRole.OWNER))
                .willReturn(response(100L));

        service.create(TestFixtures.transferRequest(10L, 12L));

        ArgumentCaptor<Transfer> captor = ArgumentCaptor.forClass(Transfer.class);
        verify(transferRepository).save(captor.capture());
        assertThat(captor.getValue().getCreatedBy()).isEqualTo(editor);
        assertThat(captor.getValue().getFromAccount()).isEqualTo(shared);
        assertThat(captor.getValue().getToAccount()).isEqualTo(editorPersonal);
    }

    @Test
    @DisplayName("leitor não transfere: 403")
    void create_viewerOnFromAccount_throwsForbidden() {
        authenticate(viewer);
        given(accountAccessService.requireAccess(10L, viewer, AccountRole.EDITOR))
                .willThrow(new ForbiddenException("sem permissão"));

        assertThatThrownBy(() -> service.create(TestFixtures.transferRequest(10L, 12L)))
                .isInstanceOf(ForbiddenException.class);
        verify(transferRepository, never()).save(any());
    }

    @Test
    @DisplayName("conta de destino de terceiro responde como não encontrada")
    void create_accountOfOutsider_throwsResourceNotFound() {
        authenticate(owner);
        givenWritable(shared, owner, AccountRole.OWNER);
        given(accountAccessService.requireAccess(99L, owner, AccountRole.EDITOR))
                .willThrow(new ResourceNotFoundException("Conta", 99L));

        assertThatThrownBy(() -> service.create(TestFixtures.transferRequest(10L, 99L)))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Conta com id 99 não encontrado.");
        verify(transferRepository, never()).save(any());
    }

    @Test
    @DisplayName("rejeita transferência para a mesma conta")
    void create_sameAccount_throwsBusinessException() {
        authenticate(owner);
        givenWritable(shared, owner, AccountRole.OWNER);

        assertThatThrownBy(() -> service.create(TestFixtures.transferRequest(10L, 10L)))
                .isInstanceOf(BusinessException.class)
                .hasMessage("A conta de destino deve ser diferente da conta de origem.");
        verify(transferRepository, never()).save(any());
    }

    @Test
    @DisplayName("origem inativa não transfere (checagem de active que faltava)")
    void create_inactiveFromAccount_throwsBusinessException() {
        authenticate(owner);
        shared.setActive(false);
        givenWritable(shared, owner, AccountRole.OWNER);

        assertThatThrownBy(() -> service.create(TestFixtures.transferRequest(10L, 11L)))
                .isInstanceOf(BusinessException.class)
                .hasMessage("A conta selecionada está inativa.");
        verify(transferRepository, never()).save(any());
    }

    @Test
    @DisplayName("destino inativo não recebe transferência")
    void create_inactiveToAccount_throwsBusinessException() {
        authenticate(owner);
        ownerPersonal.setActive(false);
        givenWritable(shared, owner, AccountRole.OWNER);
        givenWritable(ownerPersonal, owner, AccountRole.OWNER);

        assertThatThrownBy(() -> service.create(TestFixtures.transferRequest(10L, 11L)))
                .isInstanceOf(BusinessException.class)
                .hasMessage("A conta selecionada está inativa.");
        verify(transferRepository, never()).save(any());
    }

    // ---------- list / find ----------

    @Test
    @DisplayName("dona lista a drenagem do editor, com o lado dele sem papel (mascarado)")
    void listAll_drainByEditor_visibleToOwnerWithMaskedSide() {
        authenticate(owner);
        Transfer drain = TestFixtures.transfer(editor, shared, editorPersonal);
        drain.setId(100L);
        given(accountAccessService.rolesByAccountId(owner))
                .willReturn(Map.of(10L, AccountRole.OWNER, 11L, AccountRole.OWNER));
        given(transferRepository.findVisibleToUser(1L)).willReturn(List.of(drain));
        // Papel nulo no destino é o sinal para o mapper mascarar o
        // nome como "Conta externa" (provado no TransferMapperTest).
        given(transferMapper.toResponse(drain, AccountRole.OWNER, null))
                .willReturn(response(100L));

        List<TransferResponse> result = service.listAll();

        assertThat(result).extracting(TransferResponse::id).containsExactly(100L);
        verify(transferMapper).toResponse(drain, AccountRole.OWNER, null);
    }

    @Test
    @DisplayName("detalhe: leitor da conjunta vê a transferência, sem papel no outro lado")
    void findById_viewerOnOneSide_seesTransfer() {
        authenticate(viewer);
        Transfer drain = TestFixtures.transfer(editor, shared, editorPersonal);
        drain.setId(100L);
        given(transferRepository.findByIdWithDetails(100L)).willReturn(Optional.of(drain));
        given(accountAccessService.roleIn(shared, viewer)).willReturn(AccountRole.VIEWER);
        given(accountAccessService.roleIn(editorPersonal, viewer)).willReturn(null);
        given(transferMapper.toResponse(drain, AccountRole.VIEWER, null))
                .willReturn(response(100L));

        assertThat(service.findById(100L)).isEqualTo(response(100L));
    }

    @Test
    @DisplayName("detalhe: terceiro sem acesso a nenhum lado recebe 404")
    void findById_outsider_throwsResourceNotFound() {
        authenticate(outsider);
        Transfer drain = TestFixtures.transfer(editor, shared, editorPersonal);
        drain.setId(100L);
        given(transferRepository.findByIdWithDetails(100L)).willReturn(Optional.of(drain));
        given(accountAccessService.roleIn(shared, outsider)).willReturn(null);
        given(accountAccessService.roleIn(editorPersonal, outsider)).willReturn(null);

        assertThatThrownBy(() -> service.findById(100L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Transferência com id 100 não encontrado.");
    }

    // ---------- update ----------

    @Test
    @DisplayName("atualiza valor, descrição e contas sendo editor nos dois lados")
    void update_validRequest_updatesFields() {
        authenticate(owner);
        Transfer existing = TestFixtures.transfer(owner, shared, ownerPersonal);
        existing.setId(100L);
        TransferRequest request = new TransferRequest(11L, 10L,
                new BigDecimal("350.00"), "Devolução", TestFixtures.DEFAULT_DATE);
        given(transferRepository.findByIdWithDetails(100L)).willReturn(Optional.of(existing));
        given(accountAccessService.roleIn(shared, owner)).willReturn(AccountRole.OWNER);
        given(accountAccessService.roleIn(ownerPersonal, owner)).willReturn(AccountRole.OWNER);
        givenWritable(ownerPersonal, owner, AccountRole.OWNER);
        givenWritable(shared, owner, AccountRole.OWNER);
        given(transferRepository.save(existing)).willReturn(existing);
        given(transferMapper.toResponse(existing, AccountRole.OWNER, AccountRole.OWNER))
                .willReturn(response(100L));

        TransferResponse result = service.update(100L, request);

        assertThat(result).isEqualTo(response(100L));
        assertThat(existing.getFromAccount()).isEqualTo(ownerPersonal);
        assertThat(existing.getToAccount()).isEqualTo(shared);
        assertThat(existing.getAmount()).isEqualByComparingTo("350.00");
        assertThat(existing.getDescription()).isEqualTo("Devolução");
    }

    @Test
    @DisplayName("leitor não edita transferência: 403")
    void update_viewer_throwsForbidden() {
        authenticate(viewer);
        Transfer existing = TestFixtures.transfer(editor, shared, editorPersonal);
        existing.setId(100L);
        given(transferRepository.findByIdWithDetails(100L)).willReturn(Optional.of(existing));
        given(accountAccessService.roleIn(shared, viewer)).willReturn(AccountRole.VIEWER);
        given(accountAccessService.roleIn(editorPersonal, viewer)).willReturn(null);

        assertThatThrownBy(() -> service.update(100L, TestFixtures.transferRequest(10L, 12L)))
                .isInstanceOf(ForbiddenException.class);
        verify(transferRepository, never()).save(any());
    }

    @Test
    @DisplayName("editor de um lado só não edita transferência que toca conta alheia: 403")
    void update_editorOnOneSideOnly_throwsForbidden() {
        authenticate(editor);
        // Transferência da dona entre a conjunta e a pessoal dela: o
        // editor enxerga pela conjunta, mas não manda no outro lado.
        Transfer existing = TestFixtures.transfer(owner, shared, ownerPersonal);
        existing.setId(100L);
        given(transferRepository.findByIdWithDetails(100L)).willReturn(Optional.of(existing));
        given(accountAccessService.roleIn(shared, editor)).willReturn(AccountRole.EDITOR);
        given(accountAccessService.roleIn(ownerPersonal, editor)).willReturn(null);

        assertThatThrownBy(() -> service.update(100L, TestFixtures.transferRequest(10L, 12L)))
                .isInstanceOf(ForbiddenException.class);
        verify(transferRepository, never()).save(any());
    }

    @Test
    @DisplayName("terceiro editando transferência recebe 404, sem vazar existência")
    void update_outsider_throwsResourceNotFound() {
        authenticate(outsider);
        Transfer existing = TestFixtures.transfer(owner, shared, ownerPersonal);
        existing.setId(100L);
        given(transferRepository.findByIdWithDetails(100L)).willReturn(Optional.of(existing));
        given(accountAccessService.roleIn(shared, outsider)).willReturn(null);
        given(accountAccessService.roleIn(ownerPersonal, outsider)).willReturn(null);

        assertThatThrownBy(() -> service.update(100L, TestFixtures.transferRequest(10L, 11L)))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Transferência com id 100 não encontrado.");
        verify(transferRepository, never()).save(any());
    }

    @Test
    @DisplayName("editar para conta onde é só leitor falha com 403")
    void update_toViewerAccount_throwsForbidden() {
        authenticate(editor);
        Transfer existing = TestFixtures.transfer(editor, shared, editorPersonal);
        existing.setId(100L);
        given(transferRepository.findByIdWithDetails(100L)).willReturn(Optional.of(existing));
        given(accountAccessService.roleIn(shared, editor)).willReturn(AccountRole.EDITOR);
        given(accountAccessService.roleIn(editorPersonal, editor)).willReturn(AccountRole.OWNER);
        givenWritable(shared, editor, AccountRole.EDITOR);
        given(accountAccessService.requireAccess(11L, editor, AccountRole.EDITOR))
                .willThrow(new ForbiddenException("sem permissão"));

        assertThatThrownBy(() -> service.update(100L, TestFixtures.transferRequest(10L, 11L)))
                .isInstanceOf(ForbiddenException.class);
        verify(transferRepository, never()).save(any());
    }

    @Test
    @DisplayName("atualizar para a mesma conta de origem e destino falha")
    void update_sameAccount_throwsBusinessException() {
        authenticate(owner);
        Transfer existing = TestFixtures.transfer(owner, shared, ownerPersonal);
        existing.setId(100L);
        given(transferRepository.findByIdWithDetails(100L)).willReturn(Optional.of(existing));
        given(accountAccessService.roleIn(shared, owner)).willReturn(AccountRole.OWNER);
        given(accountAccessService.roleIn(ownerPersonal, owner)).willReturn(AccountRole.OWNER);
        givenWritable(shared, owner, AccountRole.OWNER);

        assertThatThrownBy(() -> service.update(100L, TestFixtures.transferRequest(10L, 10L)))
                .isInstanceOf(BusinessException.class);
        verify(transferRepository, never()).save(any());
    }

    // ---------- delete ----------

    @Test
    @DisplayName("exclui a transferência sendo editor nos dois lados")
    void delete_editorOnBothSides_deletesIt() {
        authenticate(editor);
        Transfer existing = TestFixtures.transfer(editor, shared, editorPersonal);
        existing.setId(100L);
        given(transferRepository.findByIdWithDetails(100L)).willReturn(Optional.of(existing));
        given(accountAccessService.roleIn(shared, editor)).willReturn(AccountRole.EDITOR);
        given(accountAccessService.roleIn(editorPersonal, editor)).willReturn(AccountRole.OWNER);

        service.delete(100L);

        verify(transferRepository).delete(existing);
    }

    @Test
    @DisplayName("leitor não exclui transferência: 403")
    void delete_viewer_throwsForbidden() {
        authenticate(viewer);
        Transfer existing = TestFixtures.transfer(editor, shared, editorPersonal);
        existing.setId(100L);
        given(transferRepository.findByIdWithDetails(100L)).willReturn(Optional.of(existing));
        given(accountAccessService.roleIn(shared, viewer)).willReturn(AccountRole.VIEWER);
        given(accountAccessService.roleIn(editorPersonal, viewer)).willReturn(null);

        assertThatThrownBy(() -> service.delete(100L))
                .isInstanceOf(ForbiddenException.class);
        verify(transferRepository, never()).delete(any());
    }

    @Test
    @DisplayName("excluir transferência de terceiro ou inexistente retorna 404")
    void delete_outsiderOrMissing_throwsResourceNotFound() {
        authenticate(outsider);
        given(transferRepository.findByIdWithDetails(100L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.delete(100L))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(transferRepository, never()).delete(any());
    }

    @Test
    @DisplayName("dona exclui a drenagem do editor? Não: falta editor no lado dele (403)")
    void delete_ownerWithoutAccessToOtherSide_throwsForbidden() {
        authenticate(owner);
        // A dona enxerga a drenagem e pode desfazê-la lançando outra
        // transferência de volta a partir da conjunta, mas editar ou
        // excluir o registro do editor exigiria mandar na conta
        // pessoal dele — e isso ela não pode.
        Transfer drain = TestFixtures.transfer(editor, shared, editorPersonal);
        drain.setId(100L);
        given(transferRepository.findByIdWithDetails(100L)).willReturn(Optional.of(drain));
        given(accountAccessService.roleIn(shared, owner)).willReturn(AccountRole.OWNER);
        given(accountAccessService.roleIn(editorPersonal, owner)).willReturn(null);

        assertThatThrownBy(() -> service.delete(100L))
                .isInstanceOf(ForbiddenException.class);
        verify(transferRepository, never()).delete(any());
    }

    @Test
    @DisplayName("lista: transferência de conta própria inativa continua visível para a dona")
    void listAll_ownInactiveAccount_stillVisibleToOwner() {
        authenticate(owner);
        shared.setActive(false);
        Transfer existing = TestFixtures.transfer(owner, shared, ownerPersonal);
        existing.setId(100L);
        // Conta inativa não entra no mapa de papéis (só ativas), mas o
        // dono é resolvido direto: papel OWNER, sem mascaramento.
        given(accountAccessService.rolesByAccountId(owner))
                .willReturn(Map.of(11L, AccountRole.OWNER));
        given(transferRepository.findVisibleToUser(1L)).willReturn(List.of(existing));
        given(transferMapper.toResponse(existing, AccountRole.OWNER, AccountRole.OWNER))
                .willReturn(response(100L));

        assertThat(service.listAll()).hasSize(1);
        verify(transferMapper).toResponse(existing, AccountRole.OWNER, AccountRole.OWNER);
    }
}
