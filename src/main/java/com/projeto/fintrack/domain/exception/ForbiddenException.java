package com.projeto.fintrack.domain.exception;

/**
 * A pessoa tem acesso ao recurso, mas o papel dela não permite a ação
 * (ex.: leitor tentando renomear a conta compartilhada). Vira 403.
 *
 * <p>É diferente de "não encontrado" (404), que continua sendo a
 * resposta para quem não tem acesso nenhum: terceiro não pode nem
 * descobrir que a conta existe. Quem já lê a conta sabe que ela
 * existe, então para essa pessoa o 403 é a resposta honesta — e é o
 * que permite ao frontend explicar o que aconteceu em vez de fingir
 * que a conta sumiu.
 */
public class ForbiddenException extends RuntimeException {
    public ForbiddenException(String message) {
        super(message);
    }
}
