package com.projeto.fintrack.domain.exception;

public class ResourceNotFoundException extends RuntimeException {
    public ResourceNotFoundException(String resource, Long id) {
        super(resource + " com id " + id + " não encontrado.");
    }

    // Variante para identificadores que não são numéricos, como o
    // UUID do grupo de um parcelamento.
    public ResourceNotFoundException(String resource, String id) {
        super(resource + " com id " + id + " não encontrado.");
    }
}
