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
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Testes unitários do {@link TransferService} (repositórios e mapper
 * mockados).
 *
 * <p>Regras centrais: origem e destino precisam ser contas do próprio
 * usuário e diferentes entre si. O efeito nos saldos não é testado
 * aqui — ele mora nas consultas do AccountRepository.
 */
@ExtendWith(MockitoExtension.class)
class TransferServiceTest {

    @Mock
    private TransferRepository transferRepository;
    @Mock
    private AccountRepository accountRepository;
    @Mock
    private TransferMapper transferMapper;
    @Mock
    private UserService userService;

    @InjectMocks
    private TransferService service;

    private User user;
    private Account from;
    private Account to;

    @BeforeEach
    void setUp() {
        user = TestFixtures.user(1L);
        from = TestFixtures.account(10L, user);
        to = TestFixtures.account(11L, user);
        to.setName("Poupança");
        given(userService.getAuthenticatedUser()).willReturn(user);
    }

    private TransferResponse response(Long id) {
        return new TransferResponse(id, 10L, "Conta Corrente", 11L, "Poupança",
                new BigDecimal("200.00"), "Reserva do mês", TestFixtures.DEFAULT_DATE);
    }

    // ---------- create ----------

    @Test
    @DisplayName("cria a transferência entre contas do usuário")
    void create_validRequest_savesTransfer() {
        Transfer saved = TestFixtures.transfer(user, from, to);
        saved.setId(100L);
        given(accountRepository.findByIdAndUserId(10L, 1L)).willReturn(Optional.of(from));
        given(accountRepository.findByIdAndUserId(11L, 1L)).willReturn(Optional.of(to));
        given(transferRepository.save(any(Transfer.class))).willReturn(saved);
        given(transferMapper.toResponse(saved)).willReturn(response(100L));

        TransferResponse result = service.create(TestFixtures.transferRequest(10L, 11L));

        assertThat(result).isEqualTo(response(100L));
        ArgumentCaptor<Transfer> captor = ArgumentCaptor.forClass(Transfer.class);
        verify(transferRepository).save(captor.capture());
        Transfer persisted = captor.getValue();
        assertThat(persisted.getCreatedBy()).isEqualTo(user);
        assertThat(persisted.getFromAccount()).isEqualTo(from);
        assertThat(persisted.getToAccount()).isEqualTo(to);
        assertThat(persisted.getAmount()).isEqualByComparingTo("200.00");
        assertThat(persisted.getDate()).isEqualTo(TestFixtures.DEFAULT_DATE);
    }

    @Test
    @DisplayName("rejeita transferência para a mesma conta")
    void create_sameAccount_throwsBusinessException() {
        given(accountRepository.findByIdAndUserId(10L, 1L)).willReturn(Optional.of(from));

        assertThatThrownBy(() -> service.create(TestFixtures.transferRequest(10L, 10L)))
                .isInstanceOf(BusinessException.class)
                .hasMessage("A conta de destino deve ser diferente da conta de origem.");
        verify(transferRepository, never()).save(any());
    }

    @Test
    @DisplayName("rejeita conta de destino de outro usuário como não encontrada")
    void create_accountOfAnotherUser_throwsResourceNotFound() {
        given(accountRepository.findByIdAndUserId(10L, 1L)).willReturn(Optional.of(from));
        // Conta 99 existe, mas é de outra pessoa: a consulta por
        // id+usuário não a encontra, e é isso que o teste simula.
        given(accountRepository.findByIdAndUserId(99L, 1L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.create(TestFixtures.transferRequest(10L, 99L)))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Conta com id 99 não encontrado.");
        verify(transferRepository, never()).save(any());
    }

    // ---------- list / find ----------

    @Test
    @DisplayName("lista as transferências do usuário na ordem do repositório")
    void listAll_userTransfers_returnsMappedList() {
        Transfer first = TestFixtures.transfer(user, from, to);
        first.setId(100L);
        Transfer second = TestFixtures.transfer(user, to, from);
        second.setId(101L);
        given(transferRepository.findByCreatedByIdOrderByDateDescIdDesc(1L))
                .willReturn(List.of(second, first));
        given(transferMapper.toResponse(second)).willReturn(response(101L));
        given(transferMapper.toResponse(first)).willReturn(response(100L));

        List<TransferResponse> result = service.listAll();

        assertThat(result).extracting(TransferResponse::id).containsExactly(101L, 100L);
    }

    @Test
    @DisplayName("buscar transferência de outro usuário retorna não encontrada")
    void findById_transferOfAnotherUser_throwsResourceNotFound() {
        given(transferRepository.findByIdAndCreatedById(100L, 1L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.findById(100L))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Transferência com id 100 não encontrado.");
    }

    // ---------- update ----------

    @Test
    @DisplayName("atualiza valor, descrição e contas da transferência")
    void update_validRequest_updatesFields() {
        Transfer existing = TestFixtures.transfer(user, from, to);
        existing.setId(100L);
        TransferRequest request = new TransferRequest(11L, 10L,
                new BigDecimal("350.00"), "Devolução", TestFixtures.DEFAULT_DATE);
        given(transferRepository.findByIdAndCreatedById(100L, 1L)).willReturn(Optional.of(existing));
        given(accountRepository.findByIdAndUserId(11L, 1L)).willReturn(Optional.of(to));
        given(accountRepository.findByIdAndUserId(10L, 1L)).willReturn(Optional.of(from));
        given(transferRepository.save(existing)).willReturn(existing);
        given(transferMapper.toResponse(existing)).willReturn(response(100L));

        TransferResponse result = service.update(100L, request);

        assertThat(result).isEqualTo(response(100L));
        assertThat(existing.getFromAccount()).isEqualTo(to);
        assertThat(existing.getToAccount()).isEqualTo(from);
        assertThat(existing.getAmount()).isEqualByComparingTo("350.00");
        assertThat(existing.getDescription()).isEqualTo("Devolução");
    }

    @Test
    @DisplayName("atualizar para a mesma conta de origem e destino falha")
    void update_sameAccount_throwsBusinessException() {
        Transfer existing = TestFixtures.transfer(user, from, to);
        existing.setId(100L);
        given(transferRepository.findByIdAndCreatedById(100L, 1L)).willReturn(Optional.of(existing));
        given(accountRepository.findByIdAndUserId(10L, 1L)).willReturn(Optional.of(from));

        assertThatThrownBy(() -> service.update(100L, TestFixtures.transferRequest(10L, 10L)))
                .isInstanceOf(BusinessException.class);
        verify(transferRepository, never()).save(any());
    }

    // ---------- delete ----------

    @Test
    @DisplayName("exclui a transferência do usuário")
    void delete_existingTransfer_deletesIt() {
        Transfer existing = TestFixtures.transfer(user, from, to);
        existing.setId(100L);
        given(transferRepository.findByIdAndCreatedById(100L, 1L)).willReturn(Optional.of(existing));

        service.delete(100L);

        verify(transferRepository).delete(existing);
    }

    @Test
    @DisplayName("excluir transferência inexistente retorna não encontrada")
    void delete_missingTransfer_throwsResourceNotFound() {
        given(transferRepository.findByIdAndCreatedById(100L, 1L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.delete(100L))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(transferRepository, never()).delete(any());
    }
}
