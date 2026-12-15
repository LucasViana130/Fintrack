package com.projeto.fintrack.controller;

import com.projeto.fintrack.dto.request.AlertPreferencesRequest;
import com.projeto.fintrack.dto.response.AlertPreferencesResponse;
import com.projeto.fintrack.service.AlertPreferenceService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/**
 * Preferências de alertas por e-mail. Como todo o resto da API, só
 * enxerga os dados do usuário autenticado: não existe id na URL
 * justamente para ninguém consultar ou alterar a preferência alheia.
 */
@RestController
@RequestMapping("/api/alert-preferences")
@RequiredArgsConstructor
@Tag(name = "Alertas", description = "Preferências de alertas por e-mail")
@SecurityRequirement(name = "Bearer Authentication")
public class AlertPreferenceController {

    private final AlertPreferenceService alertPreferenceService;

    @GetMapping
    @Operation(summary = "Buscar preferências de alertas do usuário autenticado")
    public AlertPreferencesResponse getMine() {
        return alertPreferenceService.getMine();
    }

    @PutMapping
    @Operation(summary = "Atualizar preferências de alertas do usuário autenticado")
    public AlertPreferencesResponse updateMine(@RequestBody AlertPreferencesRequest request) {
        return alertPreferenceService.updateMine(request);
    }
}
