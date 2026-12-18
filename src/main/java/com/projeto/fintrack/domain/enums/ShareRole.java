package com.projeto.fintrack.domain.enums;

/**
 * Papel gravado em {@code account_shares} e {@code account_share_invites}:
 * o que uma pessoa convidada pode fazer numa conta que não é dela.
 *
 * <p>Não existe {@code OWNER} aqui de propósito: o dono é o
 * {@code accounts.user_id} e nunca vira linha de compartilhamento.
 * Quem precisa do papel efetivo de qualquer pessoa numa conta —
 * incluindo o dono — usa {@link AccountRole}.
 */
public enum ShareRole {
    VIEWER,
    EDITOR
}
