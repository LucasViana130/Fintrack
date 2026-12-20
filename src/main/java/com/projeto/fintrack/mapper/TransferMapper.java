package com.projeto.fintrack.mapper;

import com.projeto.fintrack.domain.entity.Transfer;
import com.projeto.fintrack.domain.enums.AccountRole;
import com.projeto.fintrack.dto.response.TransferResponse;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

@Mapper(componentModel = "spring")
public interface TransferMapper {

    /** Nome exibido no lugar da conta que quem chama não enxerga. */
    String EXTERNAL_ACCOUNT_NAME = "Conta externa";

    // Sem os papéis de quem chama: eles não existem na entidade, são
    // resolvidos pelo service (AccountAccessService) e entram pelo
    // método abaixo. A autoria vem do próprio lançamento.
    @Mapping(target = "fromAccountId", source = "fromAccount.id")
    @Mapping(target = "fromAccountName", source = "fromAccount.name")
    @Mapping(target = "toAccountId", source = "toAccount.id")
    @Mapping(target = "toAccountName", source = "toAccount.name")
    @Mapping(target = "createdByName", source = "createdBy.name")
    @Mapping(target = "fromAccountRole", ignore = true)
    @Mapping(target = "toAccountRole", ignore = true)
    TransferResponse toResponse(Transfer transfer);

    /**
     * Resposta completa, com o papel de quem chama em cada lado.
     *
     * <p>Papel nulo significa "sem acesso a este lado": o nome da
     * conta é mascarado aqui, no último momento antes de a resposta
     * sair, para nenhum caminho de leitura esquecer o mascaramento.
     */
    default TransferResponse toResponse(Transfer transfer,
                                        AccountRole fromAccountRole,
                                        AccountRole toAccountRole) {
        TransferResponse base = toResponse(transfer);
        return new TransferResponse(
                base.id(),
                base.fromAccountId(),
                fromAccountRole == null ? EXTERNAL_ACCOUNT_NAME : base.fromAccountName(),
                base.toAccountId(),
                toAccountRole == null ? EXTERNAL_ACCOUNT_NAME : base.toAccountName(),
                base.amount(), base.description(), base.date(),
                base.createdByName(), fromAccountRole, toAccountRole);
    }
}
