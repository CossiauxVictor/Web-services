package fr.ynov.catalogue.service;

import fr.ynov.catalogue.dto.ProduitRequest;
import fr.ynov.catalogue.dto.StatistiquesResponse;
import fr.ynov.catalogue.exception.ConflitException;
import fr.ynov.catalogue.exception.ProduitIntrouvableException;
import fr.ynov.catalogue.model.Produit;
import fr.ynov.catalogue.model.StatutProduit;
import fr.ynov.catalogue.repository.ProduitRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;

@Service
@Transactional(readOnly = true)
public class ProduitService {

    private final ProduitRepository repo;

    // Injection par constructeur : dependance obligatoire, champ final, classe testable
    public ProduitService(ProduitRepository repo) {
        this.repo = repo;
    }

    public List<Produit> rechercher(String categorie, String motCle) {
        return repo.rechercher(vide(categorie) ? null : categorie, vide(motCle) ? null : motCle);
    }

    public Produit trouver(Long id) {
        return repo.findById(id).orElseThrow(() -> new ProduitIntrouvableException(id));
    }

    @Transactional
    public Produit creer(ProduitRequest demande) {
        if (repo.existsByReference(demande.reference())) {
            throw new ConflitException("La reference " + demande.reference() + " existe deja");
        }
        Produit p = new Produit(demande.nomProduit(), demande.reference(), demande.prixUnitaire(),
                demande.prixAchat(), demande.stock(), demande.categorie(), statutInitial(demande));
        return repo.save(p);
    }

    /** PUT : remplace un produit EXISTANT. Ne cree jamais de produit, ne touche ni a l'id ni a la date. */
    @Transactional
    public Produit remplacer(Long id, ProduitRequest demande) {
        Produit p = trouver(id);
        if (repo.existsByReferenceAndIdNot(demande.reference(), id)) {
            throw new ConflitException("La reference " + demande.reference() + " existe deja");
        }
        p.setNomProduit(demande.nomProduit());
        p.setReference(demande.reference());
        p.setPrixUnitaire(demande.prixUnitaire());
        p.setPrixAchat(demande.prixAchat());
        p.setStock(demande.stock());
        p.setCategorie(demande.categorie());
        p.setStatut(statutInitial(demande));
        return p; // entite geree par JPA : sauvegardee automatiquement a la fin de la transaction
    }

    @Transactional
    public void supprimer(Long id) {
        if (!repo.existsById(id)) {
            throw new ProduitIntrouvableException(id);
        }
        repo.deleteById(id);
    }

    @Transactional
    public Produit sortirDuStock(Long id, int quantite) {
        Produit p = trouver(id);
        if (p.getStatut() == StatutProduit.RETIRE) {
            throw new ConflitException("Le produit " + id + " est retire du catalogue");
        }
        if (repo.decrementerStock(id, quantite) == 0) {
            throw new ConflitException("Stock insuffisant : demande " + quantite + ", disponible " + p.getStock());
        }
        Produit apres = trouver(id);
        if (apres.getStock() == 0) {
            apres.setStatut(StatutProduit.EPUISE);
        }
        return apres;
    }

    public StatistiquesResponse statistiques() {
        List<Produit> produits = repo.findAll();
        BigDecimal valeur = produits.stream()
                .map(p -> p.getPrixAchat().multiply(BigDecimal.valueOf(p.getStock())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return new StatistiquesResponse(produits.size(), valeur);
    }

    private static StatutProduit statutInitial(ProduitRequest demande) {
        if (demande.statut() != null) {
            return demande.statut();
        }
        return demande.stock() == 0 ? StatutProduit.EPUISE : StatutProduit.EN_VENTE;
    }

    private static boolean vide(String s) {
        return s == null || s.isBlank();
    }
}
