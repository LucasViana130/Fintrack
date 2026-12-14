package com.projeto.fintrack.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Envia o e-mail de recuperação de senha pela API HTTP do Brevo.
 *
 * <p>Por que Brevo: o plano gratuito manda 300 e-mails por dia sem
 * cartão e permite verificar um remetente único, sem domínio próprio
 * — que é o caso deste projeto, hospedado em planos gratuitos. A
 * chamada é um POST simples com a chave no cabeçalho {@code api-key},
 * então usamos o {@link HttpClient} do próprio Java, sem biblioteca
 * nova.
 *
 * <p>Configuração vem só de variáveis de ambiente (ver
 * {@code .env.example}): {@code BREVO_API_KEY}, {@code MAIL_FROM_EMAIL}
 * e {@code MAIL_FROM_NAME}. <b>Sem chave ou remetente configurados, a
 * aplicação não quebra</b>: registramos um WARN e o pedido de
 * recuperação continua respondendo a mensagem genérica — quem opera o
 * deploy percebe pelo log que falta configurar. No perfil
 * {@code dev}, e só nele, o link vai para o log, para dar para testar
 * o fluxo localmente sem conta no Brevo; em produção o link nunca é
 * logado, porque log com link de recuperação é senha esperando para
 * vazar.
 *
 * <p>Falha do Brevo (rede, chave errada, remetente não verificado)
 * também não vira erro para quem pediu: logamos o status, sem o
 * token, e a resposta continua genérica. Revelar "o e-mail falhou"
 * só para contas existentes entregaria justamente a informação que a
 * resposta genérica existe para esconder.
 */
@Slf4j
@Service
public class BrevoEmailSender {

    private static final URI BREVO_ENDPOINT =
            URI.create("https://api.brevo.com/v3/smtp/email");

    private final ObjectMapper objectMapper;
    private final Environment environment;
    private final String apiKey;
    private final String fromEmail;
    private final String fromName;
    private final HttpClient httpClient;

    public BrevoEmailSender(
            ObjectMapper objectMapper,
            Environment environment,
            @Value("${application.mail.brevo-api-key:}") String apiKey,
            @Value("${application.mail.from-email:}") String fromEmail,
            @Value("${application.mail.from-name:FinTrack}") String fromName
    ) {
        this.objectMapper = objectMapper;
        this.environment = environment;
        this.apiKey = apiKey;
        this.fromEmail = fromEmail;
        this.fromName = fromName;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
    }

    /**
     * Manda o link de redefinição para o e-mail informado. Nunca
     * lança exceção: qualquer problema vira log (ver o javadoc da
     * classe para o porquê).
     */
    public void sendPasswordReset(String toEmail, String toName, String resetLink) {
        if (apiKey == null || apiKey.isBlank()
                || fromEmail == null || fromEmail.isBlank()) {
            log.warn("Recuperação de senha pedida, mas o envio de e-mail não está "
                    + "configurado (BREVO_API_KEY/MAIL_FROM_EMAIL). Nenhum e-mail foi enviado.");
            if (environment.acceptsProfiles(Profiles.of("dev"))) {
                // Só em desenvolvimento: permite testar o fluxo sem
                // conta no Brevo. Nunca faça isto em produção.
                log.info("[dev] Link de recuperação de senha para {}: {}", toEmail, resetLink);
            }
            return;
        }

        try {
            String body = objectMapper.writeValueAsString(Map.of(
                    "sender", Map.of("name", fromName, "email", fromEmail),
                    "to", List.of(Map.of("email", toEmail, "name", toName)),
                    "subject", "FinTrack — redefinição de senha",
                    "textContent", textBody(toName, resetLink),
                    "htmlContent", htmlBody(toName, resetLink)
            ));

            HttpRequest request = HttpRequest.newBuilder(BREVO_ENDPOINT)
                    .timeout(Duration.ofSeconds(10))
                    .header("api-key", apiKey)
                    .header("Content-Type", "application/json")
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();

            HttpResponse<String> response =
                    httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                // Só o status no log: o corpo da resposta do Brevo não
                // é necessário para diagnosticar e nunca queremos o
                // link/token perto de um log.
                log.error("Brevo recusou o e-mail de recuperação de senha (HTTP {}). "
                        + "Confira a chave e se o remetente está verificado.",
                        response.statusCode());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.error("Envio do e-mail de recuperação de senha interrompido.");
        } catch (Exception e) {
            log.error("Falha ao enviar o e-mail de recuperação de senha pelo Brevo: {}",
                    e.getMessage());
        }
    }

    private String textBody(String name, String resetLink) {
        return """
                Olá, %s.

                Recebemos um pedido para redefinir a senha da sua conta no FinTrack.
                Para criar uma senha nova, abra o link abaixo:

                %s

                O link vale por 1 hora e só pode ser usado uma vez. Ao redefinir
                a senha, todas as suas sessões abertas serão encerradas.

                Se não foi você que pediu, ignore este e-mail: sua senha continua
                a mesma e nada muda na sua conta.
                """.formatted(name, resetLink);
    }

    private String htmlBody(String name, String resetLink) {
        // HTML simples e inline, do jeito que cliente de e-mail gosta.
        // O nome vem do cadastro da própria pessoa, mas escapamos do
        // mesmo jeito: nome com "<" não pode virar marcação no e-mail.
        return """
                <p>Olá, %s.</p>
                <p>Recebemos um pedido para redefinir a senha da sua conta no FinTrack.</p>
                <p><a href="%s">Clique aqui para criar uma senha nova</a></p>
                <p>O link vale por 1 hora e só pode ser usado uma vez. Ao redefinir
                a senha, todas as suas sessões abertas serão encerradas.</p>
                <p>Se não foi você que pediu, ignore este e-mail: sua senha continua
                a mesma e nada muda na sua conta.</p>
                """.formatted(escapeHtml(name), resetLink);
    }

    private String escapeHtml(String value) {
        return value.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }
}
