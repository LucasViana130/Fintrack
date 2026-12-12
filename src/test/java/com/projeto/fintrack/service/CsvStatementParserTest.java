package com.projeto.fintrack.service;

import com.projeto.fintrack.domain.enums.TransactionType;
import com.projeto.fintrack.domain.exception.BusinessException;
import com.projeto.fintrack.service.CsvStatementParser.ParsedRow;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Testes do leitor de extrato: as variações de formato que banco
 * brasileiro produz (separador, valor, data, codificação) e a regra
 * de que linha ruim vira erro só dela, sem derrubar o arquivo.
 */
class CsvStatementParserTest {

    private final CsvStatementParser parser = new CsvStatementParser();
    private final LocalDate today = LocalDate.of(2026, 3, 15);

    private List<ParsedRow> parse(String csv) {
        return parser.parse(csv.getBytes(StandardCharsets.UTF_8), today);
    }

    @Test
    @DisplayName("extrato pt-BR com ponto e vírgula, milhar e R$ é interpretado")
    void parse_semicolonPtBr_readsRows() {
        List<ParsedRow> rows = parse("""
                data;descricao;valor
                10/03/2026;Salário;R$ 5.000,00
                11/03/2026;Mercado;-1.234,56
                """);

        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).isValid()).isTrue();
        assertThat(rows.get(0).type()).isEqualTo(TransactionType.INCOME);
        assertThat(rows.get(0).amount()).isEqualByComparingTo("5000.00");
        assertThat(rows.get(0).date()).isEqualTo(LocalDate.of(2026, 3, 10));
        assertThat(rows.get(1).type()).isEqualTo(TransactionType.EXPENSE);
        assertThat(rows.get(1).amount()).isEqualByComparingTo("1234.56");
    }

    @Test
    @DisplayName("extrato com vírgula e valor em inglês é interpretado")
    void parse_commaEnglish_readsRows() {
        List<ParsedRow> rows = parse("""
                date,description,amount
                2026-03-10,Salary,5000.00
                2026-03-11,Groceries,-50.00
                """);

        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).amount()).isEqualByComparingTo("5000.00");
        assertThat(rows.get(1).type()).isEqualTo(TransactionType.EXPENSE);
        assertThat(rows.get(1).amount()).isEqualByComparingTo("50.00");
    }

    @Test
    @DisplayName("campo entre aspas pode conter o delimitador e aspas escapadas")
    void parse_quotedField_keepsDelimiterInside() {
        List<ParsedRow> rows = parse("data;descricao;valor\n"
                + "10/03/2026;\"Padaria; esquina \"\"central\"\"\";-25,90\n");

        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).description()).isEqualTo("Padaria; esquina \"central\"");
        assertThat(rows.get(0).amount()).isEqualByComparingTo("25.90");
    }

    @Test
    @DisplayName("as três datas aceitas são lidas")
    void parse_dateFormats_allAccepted() {
        List<ParsedRow> rows = parse("""
                data;descricao;valor
                10/03/2026;A;-10,00
                11-03-2026;B;-10,00
                2026-03-12;C;-10,00
                """);

        assertThat(rows).extracting(ParsedRow::date).containsExactly(
                LocalDate.of(2026, 3, 10),
                LocalDate.of(2026, 3, 11),
                LocalDate.of(2026, 3, 12));
    }

    @Test
    @DisplayName("colunas extras do banco são ignoradas e nomes com acento são reconhecidos")
    void parse_extraColumnsAndAccents_ignored() {
        List<ParsedRow> rows = parse("""
                Data;Histórico;Documento;Valor (R$);Saldo
                10/03/2026;Pix recebido;123;100,00;1.100,00
                """);

        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).description()).isEqualTo("Pix recebido");
        assertThat(rows.get(0).amount()).isEqualByComparingTo("100.00");
    }

    @Test
    @DisplayName("linha inválida vira erro só dela e as demais seguem")
    void parse_invalidRow_becomesErrorOnly() {
        List<ParsedRow> rows = parse("""
                data;descricao;valor
                10/03/2026;Ok;-10,00
                32/03/2026;Data ruim;-10,00
                11/03/2026;Valor ruim;abc
                12/03/2026;Zero;0,00
                20/03/2026;Futuro;-10,00
                13/03/2026;Ok também;20,00
                """);

        assertThat(rows).hasSize(6);
        assertThat(rows.get(0).isValid()).isTrue();
        assertThat(rows.get(5).isValid()).isTrue();
        assertThat(rows.subList(1, 5)).allSatisfy(row -> {
            assertThat(row.isValid()).isFalse();
            assertThat(row.error()).isNotBlank();
        });
        assertThat(rows.get(1).line()).isEqualTo(3);
    }

    @Test
    @DisplayName("cabeçalho irreconhecível rejeita o arquivo explicando o formato")
    void parse_unknownHeader_throwsBusiness() {
        assertThatThrownBy(() -> parse("foo;bar;baz\n1;2;3\n"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("data, descrição e valor");
    }

    @Test
    @DisplayName("arquivo em ISO-8859-1 com acentos é lido")
    void parse_iso88591_readsAccents() {
        String csv = "data;descricao;valor\n10/03/2026;Açougue;-80,00\n";
        List<ParsedRow> rows = parser.parse(
                csv.getBytes(StandardCharsets.ISO_8859_1), today);

        assertThat(rows.get(0).description()).isEqualTo("Açougue");
    }

    @Test
    @DisplayName("BOM do UTF-8 não atrapalha o cabeçalho")
    void parse_utf8Bom_ignored() {
        byte[] body = "data;descricao;valor\n10/03/2026;Mercado;-10,00\n"
                .getBytes(StandardCharsets.UTF_8);
        byte[] withBom = new byte[body.length + 3];
        withBom[0] = (byte) 0xEF;
        withBom[1] = (byte) 0xBB;
        withBom[2] = (byte) 0xBF;
        System.arraycopy(body, 0, withBom, 3, body.length);

        List<ParsedRow> rows = parser.parse(withBom, today);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).isValid()).isTrue();
    }

    @Test
    @DisplayName("mais de 1000 linhas rejeita o arquivo")
    void parse_tooManyRows_throwsBusiness() {
        StringBuilder csv = new StringBuilder("data;descricao;valor\n");
        for (int i = 0; i < CsvStatementParser.MAX_ROWS + 1; i++) {
            csv.append("10/03/2026;Linha ").append(i).append(";-10,00\n");
        }

        assertThatThrownBy(() -> parse(csv.toString()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("1000");
    }

    @Test
    @DisplayName("valor só com ponto de milhar não vira centavos")
    void parse_thousandsDotOnly_readsWhole() {
        List<ParsedRow> rows = parse("""
                data;descricao;valor
                10/03/2026;Aluguel;-1.500
                """);

        assertThat(rows.get(0).amount()).isEqualTo(new BigDecimal("1500.00"));
    }
}
