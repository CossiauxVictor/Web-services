package fr.ynov.catalogue.exception;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.util.Map;
import java.util.TreeMap;

/**
 * Point unique de gestion des erreurs. Toutes les erreurs ont le meme format
 * (Problem Details, RFC 9457) et le bon code HTTP. Aucun detail technique n'est envoye au client.
 * Les erreurs standard de Spring (JSON illisible, validation @Valid...) sont gerees par la classe parente.
 */
@RestControllerAdvice
public class GestionnaireErreurs extends ResponseEntityExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(GestionnaireErreurs.class);

    @ExceptionHandler(ProduitIntrouvableException.class)
    public ProblemDetail introuvable(ProduitIntrouvableException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage());
    }

    @ExceptionHandler(ConflitException.class)
    public ProblemDetail conflit(ConflitException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage());
    }

    /** 400 avec la liste des champs invalides, pour que le client sache quoi corriger. */
    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException e,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ProblemDetail probleme = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Donnees invalides");
        Map<String, String> erreurs = new TreeMap<>();
        e.getBindingResult().getFieldErrors()
                .forEach(f -> erreurs.putIfAbsent(f.getField(), f.getDefaultMessage()));
        probleme.setProperty("erreurs", erreurs);
        return ResponseEntity.badRequest().body(probleme);
    }

    /** Contrainte de la base violee (ex. deux creations simultanees avec la meme reference). */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ProblemDetail integrite(DataIntegrityViolationException e) {
        LOG.warn("Contrainte d'integrite violee", e);
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "Donnees en conflit avec un produit existant");
    }

    /** Filet de securite : on journalise le detail cote serveur, le client recoit un message neutre. */
    @ExceptionHandler(Exception.class)
    public ProblemDetail inattendue(Exception e) {
        LOG.error("Erreur inattendue", e);
        return ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR, "Erreur interne du serveur");
    }
}
