package fr.ynov.catalogue.repository;

import fr.ynov.catalogue.model.Produit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface ProduitRepository extends JpaRepository<Produit, Long> {

    boolean existsByReference(String reference);

    boolean existsByReferenceAndIdNot(String reference, Long id);

    /** Le filtrage est fait par la base, au lieu de charger toute la table en memoire. */
    @Query("""
            select p from Produit p
            where (:categorie is null or p.categorie = :categorie)
              and (:motCle is null or lower(p.nomProduit) like lower(concat('%', :motCle, '%')))
            order by p.id
            """)
    List<Produit> rechercher(@Param("categorie") String categorie, @Param("motCle") String motCle);

    /**
     * Decrement atomique : la verification "stock suffisant" et la soustraction se font
     * dans une seule requete SQL. Deux commandes simultanees ne peuvent donc pas
     * faire passer le stock en negatif ni perdre une mise a jour.
     *
     * @return 1 si le stock a ete decremente, 0 sinon (produit absent ou stock insuffisant)
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Produit p set p.stock = p.stock - :quantite where p.id = :id and p.stock >= :quantite")
    int decrementerStock(@Param("id") Long id, @Param("quantite") int quantite);
}
