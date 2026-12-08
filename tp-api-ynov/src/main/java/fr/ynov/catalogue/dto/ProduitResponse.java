package fr.ynov.catalogue.dto;

import fr.ynov.catalogue.model.Produit;
import fr.ynov.catalogue.model.StatutProduit;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Ce que l'API renvoie au client. Le prix d'achat (donnee interne : la marge) n'y figure pas.
 */
public record ProduitResponse(
        Long id,
        String nomProduit,
        String reference,
        BigDecimal prixUnitaire,
        int stock,
        String categorie,
        StatutProduit statut,
        LocalDateTime dateCreation
) {
    public static ProduitResponse depuis(Produit p) {
        return new ProduitResponse(p.getId(), p.getNomProduit(), p.getReference(), p.getPrixUnitaire(),
                p.getStock(), p.getCategorie(), p.getStatut(), p.getDateCreation());
    }
}
