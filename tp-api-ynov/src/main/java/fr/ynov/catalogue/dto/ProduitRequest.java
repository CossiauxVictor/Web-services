package fr.ynov.catalogue.dto;

import fr.ynov.catalogue.model.StatutProduit;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/**
 * Ce que le client a le droit d'envoyer pour creer ou remplacer un produit.
 * Pas d'id ni de date de creation : c'est le serveur qui les gere (evite le mass assignment).
 */
public record ProduitRequest(
        @NotBlank @Size(max = 100) String nomProduit,
        @NotBlank @Size(max = 30) String reference,
        @NotNull @DecimalMin(value = "0.01") @Digits(integer = 8, fraction = 2) BigDecimal prixUnitaire,
        @NotNull @DecimalMin(value = "0.00") @Digits(integer = 8, fraction = 2) BigDecimal prixAchat,
        @NotNull @PositiveOrZero Integer stock,
        @Size(max = 50) String categorie,
        StatutProduit statut
) {
}
