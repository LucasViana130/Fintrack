package com.projeto.fintrack.domain.enums;

/**
 * Situação de cada linha na prévia da importação de extrato.
 *
 * <p>OK pode ser importada; DUPLICATE já existe (no banco ou repetida
 * no próprio arquivo) e vem desmarcada na tela; ERROR não pôde ser
 * interpretada e traz o motivo para a pessoa corrigir o arquivo.
 */
public enum ImportRowStatus {
    OK,
    DUPLICATE,
    ERROR
}
