package fr.ynov.catalogue.exception;

public class ProduitIntrouvableException extends RuntimeException {
    public ProduitIntrouvableException(Long id) {
        super("Aucun produit avec l'id " + id);
    }
}
