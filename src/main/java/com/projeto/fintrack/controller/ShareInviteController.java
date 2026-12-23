package com.projeto.fintrack.controller;

import com.projeto.fintrack.dto.response.AcceptInviteResponse;
import com.projeto.fintrack.dto.response.InvitePreviewResponse;
import com.projeto.fintrack.dto.response.PendingInviteResponse;
import com.projeto.fintrack.service.AccountSharingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * O lado de quem recebe o convite: prévia pública pelo link, aceite
 * pelo link e a lista de convites pendentes dentro do app.
 *
 * <p>A prévia é pública porque quem clica no e-mail pode ainda não
 * ter conta; a credencial dela é o próprio token, e o rate limit
 * cobre a rota. Aceitar exige sessão com o e-mail convidado.
 */
@RestController
@RequestMapping("/api/share-invites")
@RequiredArgsConstructor
@Tag(name = "Compartilhamento", description = "Convites e acesso compartilhado a uma conta")
public class ShareInviteController {

    private final AccountSharingService sharingService;

    // "pending" literal vence o /{token} abaixo na resolução do
    // Spring: a lista de convites para mim não é um token.
    @GetMapping("/pending")
    @Operation(summary = "Listar convites pendentes para o meu e-mail")
    public List<PendingInviteResponse> listPendingForMe() {
        return sharingService.listPendingForMe();
    }

    @PostMapping("/pending/{inviteId}/accept")
    @Operation(summary = "Aceitar um convite pendente dentro do app")
    public AcceptInviteResponse acceptPending(@PathVariable Long inviteId) {
        return sharingService.acceptPending(inviteId);
    }

    @DeleteMapping("/pending/{inviteId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Recusar um convite pendente")
    public void declinePending(@PathVariable Long inviteId) {
        sharingService.declinePending(inviteId);
    }

    @GetMapping("/{token}")
    @Operation(summary = "Prévia pública de um convite pelo link do e-mail")
    public InvitePreviewResponse preview(@PathVariable String token) {
        return sharingService.preview(token);
    }

    @PostMapping("/{token}/accept")
    @Operation(summary = "Aceitar um convite pelo link, logado com o e-mail convidado")
    public AcceptInviteResponse acceptByToken(@PathVariable String token) {
        return sharingService.acceptByToken(token);
    }
}
