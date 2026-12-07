package fr.ynov.catalogue.dto;

import java.math.BigDecimal;

/** Statistiques du catalogue, sans aucune information sur la configuration du serveur. */
public record StatistiquesResponse(long nombreProduits, BigDecimal valeurStockAuPrixAchat) {
}
