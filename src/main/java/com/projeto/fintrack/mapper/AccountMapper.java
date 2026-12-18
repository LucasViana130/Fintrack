package com.projeto.fintrack.mapper;

import com.projeto.fintrack.domain.enums.AccountRole;
import com.projeto.fintrack.dto.response.AccountResponse;
import com.projeto.fintrack.domain.entity.Account;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import java.math.BigDecimal;

@Mapper(componentModel = "spring")
public interface AccountMapper {

    // Conta aninhada em outra resposta (ex.: dentro de uma transação):
    // sem saldo e sem papel de quem chama, porque ali nenhum dos dois
    // é resolvido. O nome do dono vem da própria conta.
    @Mapping(target = "balance", ignore = true)
    @Mapping(target = "role", ignore = true)
    @Mapping(target = "shared", ignore = true)
    @Mapping(target = "ownerName", source = "user.name")
    AccountResponse toResponse(Account account);

    /**
     * Resposta do recurso de contas: saldo, papel de quem chama e
     * marca de compartilhada são calculados/resolvidos no service e
     * entram por aqui, porque nenhum deles existe na entidade.
     */
    default AccountResponse toResponseWithBalance(
            Account account, BigDecimal balance, AccountRole role, boolean shared) {
        return new AccountResponse(
                account.getId(),
                account.getName(),
                account.getType(),
                account.getDescription(),
                account.getActive(),
                balance,
                account.getCreatedAt(),
                role,
                account.getUser().getName(),
                shared
        );
    }
}
