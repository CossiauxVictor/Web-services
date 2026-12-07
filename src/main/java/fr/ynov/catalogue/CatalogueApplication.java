package fr.ynov.catalogue;

import fr.ynov.catalogue.model.Produit;
import fr.ynov.catalogue.model.StatutProduit;
import fr.ynov.catalogue.repository.ProduitRepository;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

import java.math.BigDecimal;

@SpringBootApplication
public class CatalogueApplication {

    public static void main(String[] args) {
        SpringApplication.run(CatalogueApplication.class, args);
    }

    /** Quelques produits au demarrage. */
    @Bean
    CommandLineRunner donneesDeDepart(ProduitRepository repository) {
        return args -> {
            repository.save(new Produit("Clavier mecanique", "CLAVIER-01", new BigDecimal("49.90"), new BigDecimal("21.50"), 50, "peripheriques", StatutProduit.EN_VENTE));
            repository.save(new Produit("Souris sans fil", "SOURIS-02", new BigDecimal("19.90"), new BigDecimal("7.80"), 200, "peripheriques", StatutProduit.EN_VENTE));
            repository.save(new Produit("Ecran 27 pouces", "ECRAN-03", new BigDecimal("189.00"), new BigDecimal("120.00"), 12, "ecrans", StatutProduit.EN_VENTE));
            repository.save(new Produit("Ecran 34 pouces incurve", "ECRAN-04", new BigDecimal("399.00"), new BigDecimal("260.00"), 4, "ecrans", StatutProduit.EN_VENTE));
            repository.save(new Produit("Casque audio", "CASQUE-05", new BigDecimal("59.00"), new BigDecimal("24.00"), 30, "audio", StatutProduit.RETIRE));
        };
    }
}
