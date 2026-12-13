package com.projeto.fintrack.dto.response;

import org.springframework.data.domain.Page;

import java.util.List;

/**
 * Envelope de paginação da API, com formato próprio e estável.
 *
 * <p>Antes os controllers devolviam o {@code PageImpl} do Spring Data
 * direto, e o próprio Spring avisa no log que serializar essa classe
 * não é suportado: o JSON dela é detalhe interno e pode mudar entre
 * versões, quebrando o frontend sem ninguém ter mexido no contrato.
 * Este DTO fixa os campos que a API promete.
 *
 * <p>Os nomes repetem os que o {@code PageImpl} já expunha e o
 * frontend consome ({@code content} e {@code totalPages} são os
 * usados hoje), então a troca não muda nada para quem chama. O número
 * da página vai nos dois nomes, {@code page} (o nome que o cliente
 * usa no parâmetro de entrada) e {@code number} (o nome que o
 * {@code PageImpl} expunha), para nenhum consumidor antigo quebrar.
 * Os blocos internos {@code pageable} e {@code sort} do formato
 * antigo não são repetidos de propósito: eram justamente a parte
 * instável e ninguém os lia.
 */
public record PageResponse<T>(
        List<T> content,
        int page,
        int number,
        int size,
        long totalElements,
        int totalPages,
        boolean first,
        boolean last,
        int numberOfElements,
        boolean empty
) {

    /** Monta o envelope a partir da página que veio do repositório. */
    public static <T> PageResponse<T> from(Page<T> page) {
        return new PageResponse<>(
                page.getContent(),
                page.getNumber(),
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages(),
                page.isFirst(),
                page.isLast(),
                page.getNumberOfElements(),
                page.isEmpty()
        );
    }
}
