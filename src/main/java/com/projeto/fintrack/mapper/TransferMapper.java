package com.projeto.fintrack.mapper;

import com.projeto.fintrack.domain.entity.Transfer;
import com.projeto.fintrack.dto.response.TransferResponse;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

@Mapper(componentModel = "spring")
public interface TransferMapper {

    @Mapping(target = "fromAccountId", source = "fromAccount.id")
    @Mapping(target = "fromAccountName", source = "fromAccount.name")
    @Mapping(target = "toAccountId", source = "toAccount.id")
    @Mapping(target = "toAccountName", source = "toAccount.name")
    TransferResponse toResponse(Transfer transfer);
}
