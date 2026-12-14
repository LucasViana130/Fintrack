package com.projeto.fintrack.dto.response;

// Resposta simples de confirmação, para endpoints que não devolvem um
// recurso — só uma mensagem para a interface mostrar. É o caso da
// recuperação de senha, cuja resposta precisa ser genérica de
// propósito (não revela se o e-mail está cadastrado).
public record MessageResponse(String message) {}
