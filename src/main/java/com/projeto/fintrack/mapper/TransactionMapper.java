package com.projeto.fintrack.mapper;

import com.projeto.fintrack.domain.enums.AccountRole;
import com.projeto.fintrack.dto.response.TransactionResponse;
import com.projeto.fintrack.domain.entity.Transaction;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

@Mapper(componentModel = "spring", uses = {AccountMapper.class, CategoryMapper.class})
public interface TransactionMapper {

    // Sem o papel de quem chama: ele não existe na entidade, é
    // resolvido pelo service (AccountAccessService) e entra pelo
    // método abaixo. A autoria vem do próprio lançamento.
    @Mapping(target = "account", source = "account")
    @Mapping(target = "category", source = "category")
    @Mapping(target = "createdByName", source = "createdBy.name")
    @Mapping(target = "accountRole", ignore = true)
    TransactionResponse toResponse(Transaction transaction);

    /** Resposta completa, com o papel de quem chama na conta. */
    default TransactionResponse toResponse(Transaction transaction, AccountRole accountRole) {
        TransactionResponse base = toResponse(transaction);
        return new TransactionResponse(
                base.id(), base.type(), base.amount(), base.description(), base.date(),
                base.account(), base.category(), base.createdAt(),
                base.installmentGroupId(), base.installmentNumber(), base.installmentTotal(),
                base.createdByName(), accountRole);
    }
}
