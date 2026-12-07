package fr.ynov.stock;

import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

/** Les articles et leur stock, en memoire. Aucune notion de gRPC ici. */
@Component
public class Entrepot {

    public record Article(String reference, String nom, String categorie) {
    }

    private final Map<String, Article> articles = new LinkedHashMap<>();
    private final Map<String, Integer> stocks = new LinkedHashMap<>();

    public Entrepot() {
        ajouter("CLAVIER-01", "Clavier mecanique", "peripheriques", 50);
        ajouter("SOURIS-02", "Souris sans fil", "peripheriques", 200);
        ajouter("ECRAN-03", "Ecran 27 pouces", "ecrans", 0);
        ajouter("ECRAN-04", "Ecran 34 pouces incurve", "ecrans", 4);
        ajouter("CASQUE-05", "Casque audio", "audio", 30);
    }

    private void ajouter(String reference, String nom, String categorie, int stock) {
        articles.put(reference, new Article(reference, nom, categorie));
        stocks.put(reference, stock);
    }

    public Collection<Article> articles() {
        return articles.values();
    }

    /** Le stock d'une reference ; 0 si elle est inconnue. */
    public synchronized int stock(String reference) {
        return stocks.getOrDefault(reference, 0);
    }

    /** Retire la quantite du stock si elle est disponible. Renvoie vrai si la reservation est faite. */
    public synchronized boolean reserver(String reference, int quantite) {
        int enStock = stock(reference);
        if (quantite <= 0 || quantite > enStock) {
            return false;
        }
        stocks.put(reference, enStock - quantite);
        return true;
    }
}
