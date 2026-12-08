package fr.ynov.catalogue.exception;

/** La requete est valide mais incompatible avec l'etat actuel (stock insuffisant, reference deja prise). */
public class ConflitException extends RuntimeException {
    public ConflitException(String message) {
        super(message);
    }
}
