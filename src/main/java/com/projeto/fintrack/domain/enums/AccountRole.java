package com.projeto.fintrack.domain.enums;

/**
 * Papel efetivo de uma pessoa numa conta, já resolvido: dono, editor
 * ou leitor. É o que a API devolve em {@code AccountResponse.role} e o
 * que o {@code AccountAccessService} compara ao autorizar uma ação.
 *
 * <p>A ordem de declaração é a hierarquia de poder — leitor &lt; editor
 * &lt; dono — e {@link #atLeast(AccountRole)} depende dela. Não
 * reordene as constantes sem revisar essa comparação.
 */
public enum AccountRole {
    VIEWER,
    EDITOR,
    OWNER;

    /** Este papel pode tudo o que {@code minimum} pode (ou mais)? */
    public boolean atLeast(AccountRole minimum) {
        return ordinal() >= minimum.ordinal();
    }

    /** Converte o papel gravado do convidado no papel efetivo dele. */
    public static AccountRole fromShareRole(ShareRole shareRole) {
        return valueOf(shareRole.name());
    }
}
