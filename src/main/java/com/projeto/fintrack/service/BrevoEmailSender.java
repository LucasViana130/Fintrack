package com.projeto.fintrack.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.projeto.fintrack.observability.BusinessMetrics;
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
 * Envia os e-mails do FinTrack pela API HTTP do Brevo (recuperação de
 * senha, alertas e convite de compartilhamento).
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
    private final BusinessMetrics businessMetrics;

    public BrevoEmailSender(
            ObjectMapper objectMapper,
            Environment environment,
            BusinessMetrics businessMetrics,
            @Value("${application.mail.brevo-api-key:}") String apiKey,
            @Value("${application.mail.from-email:}") String fromEmail,
            @Value("${application.mail.from-name:FinTrack}") String fromName
    ) {
        this.objectMapper = objectMapper;
        this.environment = environment;
        this.businessMetrics = businessMetrics;
        this.apiKey = apiKey;
        this.fromEmail = fromEmail;
        this.fromName = fromName;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
    }

    /** Se há chave e remetente configurados para tentar enviar. */
    public boolean isConfigured() {
        return apiKey != null && !apiKey.isBlank()
                && fromEmail != null && !fromEmail.isBlank();
    }

    /**
     * Manda o link de redefinição para o e-mail informado. Nunca
     * lança exceção: qualquer problema vira log (ver o javadoc da
     * classe para o porquê).
     */
    public void sendPasswordReset(String toEmail, String toName, String resetLink) {
        if (!isConfigured()) {
            log.warn("Recuperação de senha pedida, mas o envio de e-mail não está "
                    + "configurado (BREVO_API_KEY/MAIL_FROM_EMAIL). Nenhum e-mail foi enviado.");
            if (environment.acceptsProfiles(Profiles.of("dev"))) {
                // Só em desenvolvimento: permite testar o fluxo sem
                // conta no Brevo. Nunca faça isto em produção.
                log.info("[dev] Link de recuperação de senha para {}: {}", toEmail, resetLink);
            }
            return;
        }
        sendEmail(toEmail, toName, "FinTrack — redefinição de senha",
                textBody(toName, resetLink), htmlBody(toName, resetLink),
                "e-mail de recuperação de senha");
    }

    /**
     * Manda o convite para compartilhar uma conta e diz se o e-mail
     * saiu — diferente da recuperação de senha, aqui quem convidou
     * pode (e precisa) saber se o convite chegou, para reenviar.
     *
     * <p>O texto se adapta a quem já tem conta ou não ("aceite" ×
     * "crie sua conta e aceite"), mas essa informação fica só no
     * e-mail: a resposta para o dono nunca revela se o e-mail
     * convidado já é cadastrado.
     *
     * @return true se o Brevo aceitou o envio
     */
    public boolean sendAccountShareInvite(String toEmail, String inviterName,
                                          String accountName, String roleLabel,
                                          String inviteLink, boolean hasAccount) {
        if (!isConfigured()) {
            log.warn("Convite de compartilhamento criado, mas o envio de e-mail não está "
                    + "configurado (BREVO_API_KEY/MAIL_FROM_EMAIL). Nenhum e-mail foi enviado.");
            if (environment.acceptsProfiles(Profiles.of("dev"))) {
                // Só em desenvolvimento, como no link de recuperação:
                // permite testar o fluxo sem conta no Brevo.
                log.info("[dev] Link de convite de compartilhamento para {}: {}",
                        toEmail, inviteLink);
            }
            return false;
        }
        // O nome do destinatário é o próprio e-mail: quem convida não
        // necessariamente sabe (nem precisa dizer) o nome da pessoa.
        return sendEmail(toEmail, toEmail,
                "FinTrack — convite para compartilhar uma conta",
                inviteTextBody(inviterName, accountName, roleLabel, inviteLink, hasAccount),
                inviteHtmlBody(inviterName, accountName, roleLabel, inviteLink, hasAccount),
                "e-mail de convite de compartilhamento");
    }

    private String inviteTextBody(String inviterName, String accountName,
                                  String roleLabel, String inviteLink,
                                  boolean hasAccount) {
        String nextStep = hasAccount
                ? "Abra o link abaixo, entre com este e-mail e aceite o convite:"
                : "Abra o link abaixo, crie sua conta gratuita com este e-mail e aceite o convite:";
        return """
                Olá.

                %s convidou você para acompanhar a conta "%s" no FinTrack,
                com permissão de %s.

                %s

                %s

                O convite vale por 7 dias e só pode ser aceito por quem
                estiver logado com este e-mail. Se você não conhece quem
                convidou, ignore este e-mail: nada muda para você.
                """.formatted(inviterName, accountName, roleLabel, nextStep, inviteLink);
    }

    private String inviteHtmlBody(String inviterName, String accountName,
                                  String roleLabel, String inviteLink,
                                  boolean hasAccount) {
        String nextStep = hasAccount
                ? "Abra o link abaixo, entre com este e-mail e aceite o convite:"
                : "Abra o link abaixo, crie sua conta gratuita com este e-mail e aceite o convite:";
        // Nomes vêm de cadastro/conta de outra pessoa: escapados para
        // um "<" no nome não virar marcação no e-mail.
        return """
                <p>Olá.</p>
                <p>%s convidou você para acompanhar a conta &quot;%s&quot; no FinTrack,
                com permissão de %s.</p>
                <p>%s</p>
                <p><a href="%s">Ver o convite</a></p>
                <p>O convite vale por 7 dias e só pode ser aceito por quem
                estiver logado com este e-mail. Se você não conhece quem
                convidou, ignore este e-mail: nada muda para você.</p>
                """.formatted(escapeHtml(inviterName), escapeHtml(accountName),
                escapeHtml(roleLabel), nextStep, inviteLink);
    }

    /**
     * Envia um e-mail qualquer pelo Brevo e diz se ele foi aceito.
     *
     * <p>É o caminho comum de todos os e-mails do sistema: quem chama
     * monta assunto e corpo, e aqui ficam a chamada HTTP e o
     * tratamento de falha. Nunca lança exceção — falha de e-mail não
     * pode derrubar a operação que o disparou (um lançamento
     * financeiro, por exemplo). Quem precisa saber se saiu usa o
     * retorno; quem não pode revelar falha (recuperação de senha)
     * simplesmente ignora.
     *
     * @param logContext descrição curta para o log, sem dado sensível
     * @return true se o Brevo aceitou o envio
     */
    public boolean sendEmail(String toEmail, String toName, String subject,
                             String textContent, String htmlContent, String logContext) {
        if (!isConfigured()) {
            log.warn("Envio de {} pedido, mas o e-mail não está configurado "
                    + "(BREVO_API_KEY/MAIL_FROM_EMAIL). Nenhum e-mail foi enviado.", logContext);
            return false;
        }

        try {
            String body = objectMapper.writeValueAsString(Map.of(
                    "sender", Map.of("name", fromName, "email", fromEmail),
                    "to", List.of(Map.of("email", toEmail, "name", toName)),
                    "subject", subject,
                    "textContent", textContent,
                    "htmlContent", htmlContent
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
                // é necessário para diagnosticar e nunca queremos dado
                // sensível perto de um log.
                log.error("Brevo recusou o {} (HTTP {}). "
                        + "Confira a chave e se o remetente está verificado.",
                        logContext, response.statusCode());
                return false;
            }
            businessMetrics.emailSent();
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.error("Envio do {} interrompido.", logContext);
            return false;
        } catch (Exception e) {
            log.error("Falha ao enviar o {} pelo Brevo: {}", logContext, e.getMessage());
            return false;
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

    // Quem monta HTML de e-mail fora daqui usa o mesmo escape.
    static String escapeHtml(String value) {
        return value.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }
}
