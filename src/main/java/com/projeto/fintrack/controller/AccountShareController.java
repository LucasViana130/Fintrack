package com.projeto.fintrack.controller;

import com.projeto.fintrack.dto.request.ShareInviteRequest;
import com.projeto.fintrack.dto.request.ShareRoleRequest;
import com.projeto.fintrack.dto.response.AccountShareMemberResponse;
import com.projeto.fintrack.dto.response.AccountSharingResponse;
import com.projeto.fintrack.dto.response.InviteCreatedResponse;
import com.projeto.fintrack.service.AccountSharingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Compartilhamento de uma conta, do ponto de vista dela: convidar,
 * ver quem tem acesso, trocar papel, revogar e sair. Convidar,
 * trocar papel e revogar são só do dono; sair é do convidado. O
 * aceite pelo link e a lista de convites para mim moram em
 * {@link ShareInviteController}, porque não são de uma conta só.
 */
@RestController
@RequestMapping("/api/accounts/{accountId}/shares")
@RequiredArgsConstructor
@Tag(name = "Compartilhamento", description = "Convites e acesso compartilhado a uma conta")
@SecurityRequirement(name = "Bearer")
public class AccountShareController {

    private final AccountSharingService sharingService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Convidar uma pessoa para a conta (somente o dono)")
    public InviteCreatedResponse invite(@PathVariable Long accountId,
                                        @Valid @RequestBody ShareInviteRequest request) {
        return sharingService.invite(accountId, request);
    }

    @GetMapping
    @Operation(summary = "Listar membros e convites pendentes da conta (somente o dono)")
    public AccountSharingResponse listSharing(@PathVariable Long accountId) {
        return sharingService.listSharing(accountId);
    }

    @PatchMapping("/{userId}")
    @Operation(summary = "Trocar o papel de quem tem acesso (somente o dono)")
    public AccountShareMemberResponse changeRole(@PathVariable Long accountId,
                                                 @PathVariable Long userId,
                                                 @Valid @RequestBody ShareRoleRequest request) {
        return sharingService.changeRole(accountId, userId, request);
    }

    @DeleteMapping("/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Revogar o acesso de um convidado (somente o dono)")
    public void revoke(@PathVariable Long accountId, @PathVariable Long userId) {
        sharingService.revoke(accountId, userId);
    }

    // "me" literal vence o /{userId} acima na resolução do Spring:
    // sair é a única ação de compartilhamento do próprio convidado.
    @DeleteMapping("/me")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Sair do compartilhamento da conta")
    public void leave(@PathVariable Long accountId) {
        sharingService.leave(accountId);
    }

    @PostMapping("/invites/{inviteId}/resend")
    @Operation(summary = "Reenviar um convite pendente com link novo (somente o dono)")
    public InviteCreatedResponse resendInvite(@PathVariable Long accountId,
                                              @PathVariable Long inviteId) {
        return sharingService.resendInvite(accountId, inviteId);
    }

    @DeleteMapping("/invites/{inviteId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Cancelar um convite pendente (somente o dono)")
    public void cancelInvite(@PathVariable Long accountId,
                             @PathVariable Long inviteId) {
        sharingService.cancelInvite(accountId, inviteId);
    }
}
