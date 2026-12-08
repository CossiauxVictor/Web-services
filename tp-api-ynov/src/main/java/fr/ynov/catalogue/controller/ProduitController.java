package fr.ynov.catalogue.controller;

import fr.ynov.catalogue.dto.ProduitRequest;
import fr.ynov.catalogue.dto.ProduitResponse;
import fr.ynov.catalogue.dto.SortieStockRequest;
import fr.ynov.catalogue.dto.StatistiquesResponse;
import fr.ynov.catalogue.model.Produit;
import fr.ynov.catalogue.service.ProduitService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.util.List;

/**
 * Une ressource (/produits), des methodes HTTP qui portent l'action, des codes HTTP corrects.
 * Le controleur ne parle qu'au service, jamais directement au repository.
 */
@RestController
@RequestMapping("/api/v1")
public class ProduitController {

    private final ProduitService service;

    public ProduitController(ProduitService service) {
        this.service = service;
    }

    /** Liste + recherche : GET /api/v1/produits?categorie=ecrans&motCle=27 */
    @GetMapping("/produits")
    public List<ProduitResponse> lister(@RequestParam(required = false) String categorie,
                                        @RequestParam(required = false) String motCle) {
        return service.rechercher(categorie, motCle).stream().map(ProduitResponse::depuis).toList();
    }

    @GetMapping("/produits/{id}")
    public ProduitResponse trouver(@PathVariable Long id) {
        return ProduitResponse.depuis(service.trouver(id));
    }

    /** 201 Created + en-tete Location qui donne l'URL du nouveau produit. */
    @PostMapping("/produits")
    public ResponseEntity<ProduitResponse> creer(@Valid @RequestBody ProduitRequest demande) {
        Produit cree = service.creer(demande);
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}").buildAndExpand(cree.getId()).toUri();
        return ResponseEntity.created(location).body(ProduitResponse.depuis(cree));
    }

    @PutMapping("/produits/{id}")
    public ProduitResponse remplacer(@PathVariable Long id, @Valid @RequestBody ProduitRequest demande) {
        return ProduitResponse.depuis(service.remplacer(id, demande));
    }

    @DeleteMapping("/produits/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void supprimer(@PathVariable Long id) {
        service.supprimer(id);
    }

    /** Action metier sur le stock : POST (non idempotent), jamais GET. */
    @PostMapping("/produits/{id}/sorties-stock")
    public ProduitResponse sortirDuStock(@PathVariable Long id, @Valid @RequestBody SortieStockRequest demande) {
        return ProduitResponse.depuis(service.sortirDuStock(id, demande.quantite()));
    }

    /** Remplace /api/tout : uniquement des statistiques metier, plus aucune info de configuration. */
    @GetMapping("/statistiques")
    public StatistiquesResponse statistiques() {
        return service.statistiques();
    }
}
