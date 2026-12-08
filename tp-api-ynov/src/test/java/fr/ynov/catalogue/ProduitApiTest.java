package fr.ynov.catalogue;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Chaque test rejoue un des problemes trouves sur l'API d'origine et verifie qu'il est corrige. */
@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD) // base remise a zero entre tests
class ProduitApiTest {

    private static final String PRODUIT_VALIDE = """
            {"nomProduit":"Webcam HD","reference":"WEBCAM-06","prixUnitaire":39.90,
             "prixAchat":15.00,"stock":10,"categorie":"peripheriques"}""";

    @Autowired
    MockMvc mvc;

    @Test
    void liste_sans_prix_achat() throws Exception {
        mvc.perform(get("/api/v1/produits"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(5)))
                .andExpect(jsonPath("$[0].prixAchat").doesNotExist());
    }

    @Test
    void recherche_par_categorie_et_mot_cle() throws Exception {
        mvc.perform(get("/api/v1/produits").param("categorie", "ecrans").param("motCle", "34"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(1)))
                .andExpect(jsonPath("$[0].reference").value("ECRAN-04"));
    }

    @Test
    void produit_inconnu_renvoie_404_sans_detail_technique() throws Exception {
        mvc.perform(get("/api/v1/produits/999"))
                .andExpect(status().isNotFound())
                .andExpect(content().string(not(containsString("java."))));
    }

    @Test
    void creation_renvoie_201_et_location() throws Exception {
        mvc.perform(post("/api/v1/produits").contentType(MediaType.APPLICATION_JSON).content(PRODUIT_VALIDE))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", containsString("/api/v1/produits/6")))
                .andExpect(jsonPath("$.statut").value("EN_VENTE"));
    }

    @Test
    void creation_ignore_l_id_envoye_par_le_client() throws Exception {
        String avecId = PRODUIT_VALIDE.replace("{", "{\"id\":2,");
        mvc.perform(post("/api/v1/produits").contentType(MediaType.APPLICATION_JSON).content(avecId))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(6));
        mvc.perform(get("/api/v1/produits/2"))
                .andExpect(jsonPath("$.nomProduit").value("Souris sans fil"));
    }

    @Test
    void creation_invalide_renvoie_400() throws Exception {
        mvc.perform(post("/api/v1/produits").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nomProduit\":\"\",\"prixUnitaire\":-5}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.erreurs.nomProduit").exists())
                .andExpect(jsonPath("$.erreurs.prixUnitaire").exists());
    }

    @Test
    void reference_en_double_renvoie_409() throws Exception {
        String doublon = PRODUIT_VALIDE.replace("WEBCAM-06", "CLAVIER-01");
        mvc.perform(post("/api/v1/produits").contentType(MediaType.APPLICATION_JSON).content(doublon))
                .andExpect(status().isConflict());
    }

    @Test
    void put_sur_produit_inconnu_renvoie_404_et_ne_cree_rien() throws Exception {
        mvc.perform(put("/api/v1/produits/999").contentType(MediaType.APPLICATION_JSON).content(PRODUIT_VALIDE))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/produits")).andExpect(jsonPath("$", hasSize(5)));
    }

    @Test
    void put_incomplet_refuse_au_lieu_d_effacer_les_champs() throws Exception {
        mvc.perform(put("/api/v1/produits/3").contentType(MediaType.APPLICATION_JSON).content("{\"stock\":5}"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/produits/3"))
                .andExpect(jsonPath("$.nomProduit").value("Ecran 27 pouces"));
    }

    @Test
    void suppression_renvoie_204_puis_404() throws Exception {
        mvc.perform(delete("/api/v1/produits/1")).andExpect(status().isNoContent());
        mvc.perform(delete("/api/v1/produits/1")).andExpect(status().isNotFound());
    }

    @Test
    void sortie_de_stock_normale() throws Exception {
        mvc.perform(post("/api/v1/produits/4/sorties-stock").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantite\":4}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stock").value(0))
                .andExpect(jsonPath("$.statut").value("EPUISE"));
    }

    @Test
    void sortie_de_stock_superieure_au_stock_renvoie_409() throws Exception {
        mvc.perform(post("/api/v1/produits/4/sorties-stock").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantite\":10}"))
                .andExpect(status().isConflict());
        mvc.perform(get("/api/v1/produits/4")).andExpect(jsonPath("$.stock").value(4));
    }

    @Test
    void sortie_de_stock_negative_renvoie_400() throws Exception {
        mvc.perform(post("/api/v1/produits/1/sorties-stock").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"quantite\":-1000}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void anciennes_routes_get_destructrices_n_existent_plus() throws Exception {
        mvc.perform(get("/api/deleteProduit").param("id", "1")).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/produits/1")).andExpect(status().isOk());
    }

    @Test
    void statistiques_sans_configuration_serveur() throws Exception {
        mvc.perform(get("/api/v1/statistiques"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nombreProduits").value(5))
                .andExpect(jsonPath("$.configuration").doesNotExist())
                .andExpect(content().string(not(containsString("jdbc"))));
        mvc.perform(get("/api/tout")).andExpect(status().isNotFound());
    }
}
