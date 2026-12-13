package com.projeto.fintrack.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.projeto.fintrack.dto.response.PageResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Testes do envelope de paginação da API.
 *
 * <p>O ponto aqui é o contrato: o frontend lê {@code content} e
 * {@code totalPages} da listagem de transações, e esses campos — com
 * esses nomes — precisam continuar existindo depois da troca do
 * {@code PageImpl} pelo DTO próprio.
 */
class PageResponseTest {

    @Test
    @DisplayName("monta o envelope a partir da página do repositório")
    void from_page_copiesContentAndMetadata() {
        // Página 1 (segunda) de tamanho 2, com 5 registros no total.
        var page = new PageImpl<>(List.of("c", "d"), PageRequest.of(1, 2), 5);

        PageResponse<String> result = PageResponse.from(page);

        assertThat(result.content()).containsExactly("c", "d");
        assertThat(result.page()).isEqualTo(1);
        assertThat(result.number()).isEqualTo(1);
        assertThat(result.size()).isEqualTo(2);
        assertThat(result.totalElements()).isEqualTo(5);
        assertThat(result.totalPages()).isEqualTo(3);
        assertThat(result.first()).isFalse();
        assertThat(result.last()).isFalse();
        assertThat(result.numberOfElements()).isEqualTo(2);
        assertThat(result.empty()).isFalse();
    }

    @Test
    @DisplayName("JSON mantém os campos que o frontend consome, sem os blocos internos do PageImpl")
    void serialization_keepsFrontendFields() throws Exception {
        var page = new PageImpl<>(List.of("a"), PageRequest.of(0, 10), 1);

        JsonNode json = new ObjectMapper()
                .readTree(new ObjectMapper().writeValueAsString(PageResponse.from(page)));

        assertThat(json.get("content").get(0).asText()).isEqualTo("a");
        assertThat(json.get("totalPages").asInt()).isEqualTo(1);
        assertThat(json.get("totalElements").asLong()).isEqualTo(1);
        assertThat(json.get("page").asInt()).isZero();
        assertThat(json.get("number").asInt()).isZero();
        assertThat(json.get("size").asInt()).isEqualTo(10);
        assertThat(json.get("first").asBoolean()).isTrue();
        assertThat(json.get("last").asBoolean()).isTrue();
        // Os detalhes internos do PageImpl não vazam mais para a API.
        assertThat(json.has("pageable")).isFalse();
        assertThat(json.has("sort")).isFalse();
    }
}
