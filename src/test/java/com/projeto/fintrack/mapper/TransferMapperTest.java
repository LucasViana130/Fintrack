package com.projeto.fintrack.mapper;

import com.projeto.fintrack.domain.entity.Account;
import com.projeto.fintrack.domain.entity.Transfer;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.enums.AccountRole;
import com.projeto.fintrack.dto.response.TransferResponse;
import com.projeto.fintrack.support.TestFixtures;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Teste do {@link TransferMapper} no mascaramento: o lado da
 * transferência que quem chama não enxerga sai como "Conta externa",
 * com papel nulo, e o lado conhecido sai com nome e papel de verdade.
 * É o que permite a drenagem ser visível sem vazar a conta do outro.
 */
class TransferMapperTest {

    private final TransferMapper transferMapper = new TransferMapperImpl();

    private Transfer drain() {
        User owner = TestFixtures.user(1L);
        owner.setName("Dona");
        User editor = TestFixtures.user(2L);
        editor.setName("Editor");
        Account shared = TestFixtures.account(10L, owner);
        shared.setName("Conjunta");
        Account editorPersonal = TestFixtures.account(12L, editor);
        editorPersonal.setName("Pessoal do Editor");
        Transfer transfer = TestFixtures.transfer(editor, shared, editorPersonal);
        transfer.setId(100L);
        return transfer;
    }

    @Test
    @DisplayName("dona vê a saída da conjunta e o destino mascarado, com autoria do editor")
    void toResponse_ownerView_masksDestination() {
        TransferResponse response =
                transferMapper.toResponse(drain(), AccountRole.OWNER, null);

        assertThat(response.fromAccountName()).isEqualTo("Conjunta");
        assertThat(response.fromAccountRole()).isEqualTo(AccountRole.OWNER);
        assertThat(response.toAccountName()).isEqualTo("Conta externa");
        assertThat(response.toAccountRole()).isNull();
        assertThat(response.createdByName()).isEqualTo("Editor");
        // Valor e data continuam visíveis: mascarar é o nome da
        // conta, não o fato de o dinheiro ter saído.
        assertThat(response.amount()).isEqualByComparingTo("200.00");
        assertThat(response.date()).isEqualTo(TestFixtures.DEFAULT_DATE);
    }

    @Test
    @DisplayName("editor vê os dois lados com nome e papel, sem mascaramento")
    void toResponse_editorView_showsBothSides() {
        TransferResponse response =
                transferMapper.toResponse(drain(), AccountRole.EDITOR, AccountRole.OWNER);

        assertThat(response.fromAccountName()).isEqualTo("Conjunta");
        assertThat(response.toAccountName()).isEqualTo("Pessoal do Editor");
        assertThat(response.fromAccountRole()).isEqualTo(AccountRole.EDITOR);
        assertThat(response.toAccountRole()).isEqualTo(AccountRole.OWNER);
    }

    @Test
    @DisplayName("origem sem acesso também mascara (transferência recebida de fora)")
    void toResponse_noAccessToOrigin_masksOrigin() {
        TransferResponse response =
                transferMapper.toResponse(drain(), null, AccountRole.OWNER);

        assertThat(response.fromAccountName()).isEqualTo("Conta externa");
        assertThat(response.fromAccountRole()).isNull();
        assertThat(response.toAccountName()).isEqualTo("Pessoal do Editor");
    }
}
