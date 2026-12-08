package fr.ynov.catalogue.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/** Quantite a retirer du stock : strictement positive (une quantite negative ajouterait du stock). */
public record SortieStockRequest(@NotNull @Positive Integer quantite) {
}
