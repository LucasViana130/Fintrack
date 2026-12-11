package com.projeto.fintrack.service;

import com.auth0.jwt.JWT;
import com.auth0.jwt.interfaces.DecodedJWT;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.support.TestFixtures;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Testes do {@link JwtService} sem Mockito e sem Spring: é lógica pura
 * de assinar e verificar tokens, então instanciamos a classe na mão e
 * injetamos segredo/expiração com {@link ReflectionTestUtils} (os campos
 * são privados e normalmente preenchidos pelo Spring via {@code @Value}).
 *
 * <p>O contrato que importa: token válido devolve o e-mail do dono;
 * qualquer problema — expirado, adulterado, outro segredo, lixo —
 * devolve {@code Optional.empty()} sem lançar exceção, porque quem chama
 * (o filtro de segurança) trata "vazio" como "não autenticado" (401).
 */
class JwtServiceTest {

    /** Segredo só de teste, com mais de 32 caracteres como o service exige. */
    private static final String TEST_SECRET = "segredo-de-teste-jwt-com-mais-de-32-caracteres";

    /** Monta um JwtService pronto, como o Spring faria na inicialização. */
    private JwtService jwtService(String secret, long expirationMillis) {
        JwtService service = new JwtService();
        ReflectionTestUtils.setField(service, "secret", secret);
        ReflectionTestUtils.setField(service, "expiration", expirationMillis);
        service.init();
        return service;
    }

    @Test
    @DisplayName("token gerado é válido e carrega e-mail como subject e userId como claim")
    void generateToken_validUser_tokenCarriesEmailAndUserId() {
        JwtService service = jwtService(TEST_SECRET, 3_600_000L);
        User user = TestFixtures.user(42L);
        user.setEmail("lucas@teste.example.com");

        String token = service.generateToken(user);

        assertThat(service.validateAndGetEmail(token))
                .contains("lucas@teste.example.com");
        DecodedJWT decoded = JWT.decode(token);
        assertThat(decoded.getSubject()).isEqualTo("lucas@teste.example.com");
        assertThat(decoded.getClaim("userId").asLong()).isEqualTo(42L);
        assertThat(decoded.getExpiresAt()).isAfter(decoded.getIssuedAt());
    }

    @Test
    @DisplayName("token expirado é inválido")
    void validateAndGetEmail_expiredToken_returnsEmpty() {
        // Expiração negativa: o token já nasce vencido, sem precisar
        // esperar nem mexer no relógio da máquina.
        JwtService service = jwtService(TEST_SECRET, -60_000L);
        String token = service.generateToken(TestFixtures.user(1L));

        assertThat(service.validateAndGetEmail(token)).isEmpty();
    }

    @Test
    @DisplayName("token com assinatura adulterada é inválido")
    void validateAndGetEmail_tamperedSignature_returnsEmpty() {
        JwtService service = jwtService(TEST_SECRET, 3_600_000L);
        String token = service.generateToken(TestFixtures.user(1L));

        // Troca o primeiro caractere da assinatura (depois do último '.')
        // por outro diferente. Não usamos o último caractere: no Base64
        // ele carrega bits de preenchimento que são ignorados na
        // decodificação, então trocá-lo às vezes não muda a assinatura
        // de verdade e o token continua válido (teste instável).
        int signatureStart = token.lastIndexOf('.') + 1;
        char first = token.charAt(signatureStart);
        String tampered = token.substring(0, signatureStart)
                + (first == 'A' ? 'B' : 'A')
                + token.substring(signatureStart + 1);

        assertThat(service.validateAndGetEmail(tampered)).isEmpty();
    }

    @Test
    @DisplayName("token assinado com outro segredo é inválido")
    void validateAndGetEmail_signedWithAnotherSecret_returnsEmpty() {
        JwtService issuer = jwtService("outro-segredo-de-teste-com-mais-de-32-chars", 3_600_000L);
        JwtService verifier = jwtService(TEST_SECRET, 3_600_000L);
        String foreignToken = issuer.generateToken(TestFixtures.user(1L));

        assertThat(verifier.validateAndGetEmail(foreignToken)).isEmpty();
    }

    @Test
    @DisplayName("texto que não é um JWT é inválido e não lança exceção")
    void validateAndGetEmail_notAJwt_returnsEmptyWithoutThrowing() {
        JwtService service = jwtService(TEST_SECRET, 3_600_000L);

        Optional<String> result = service.validateAndGetEmail("isso-nao-e-um-token");

        assertThat(result).isEmpty();
    }

    @Test
    @DisplayName("segredo com menos de 32 caracteres impede a inicialização com mensagem clara")
    void init_shortSecret_throwsIllegalStateWithClearMessage() {
        JwtService service = new JwtService();
        ReflectionTestUtils.setField(service, "secret", "curto");
        ReflectionTestUtils.setField(service, "expiration", 3_600_000L);

        // Falhar ao subir é melhor que assinar tokens com segredo fraco:
        // o erro aparece no deploy, não como brecha de segurança depois.
        assertThatThrownBy(service::init)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("JWT_SECRET deve ter pelo menos 32 caracteres");
    }
}
