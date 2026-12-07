package fr.ynov.boutique;

import fr.ynov.stock.grpc.BilanInventaire;
import fr.ynov.stock.grpc.Comptage;
import fr.ynov.stock.grpc.DemandeReservation;
import fr.ynov.stock.grpc.DemandeStock;
import fr.ynov.stock.grpc.FiltreProduits;
import fr.ynov.stock.grpc.Produit;
import fr.ynov.stock.grpc.ReponseReservation;
import fr.ynov.stock.grpc.ReponseStock;
import fr.ynov.stock.grpc.StockServiceGrpc;
import io.grpc.stub.StreamObserver;
import net.devh.boot.grpc.client.inject.GrpcClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** L'API HTTP de la boutique. Chaque adresse declenche un appel gRPC vers le serveur de stock. */
@RestController
public class StockController {

    /** Ce que la boutique renvoie en JSON a son propre client. */
    public record StockVu(String reference, int quantiteDisponible, boolean disponible) {
    }

    public record ProduitVu(String reference, String nom, String categorie, int stock) {
    }

    public record ComptageEnvoye(String reference, int quantiteComptee) {
    }

    public record BilanVu(int referencesComptees, int ecarts, List<String> referencesEnEcart) {
    }

    public record ReservationDemandee(String reference, int quantite) {
    }

    public record ReservationVue(String reference, boolean acceptee, int stockRestant, String motif) {
    }

    private static final Logger log = LoggerFactory.getLogger(StockController.class);

    /** Le client "bloquant" : chaque appel attend la reponse. Genere a partir de stock.proto. */
    @GrpcClient("stock")
    private StockServiceGrpc.StockServiceBlockingStub stock;

    /** Le client "asynchrone" : indispensable des que c'est le client qui envoie un flux. */
    @GrpcClient("stock")
    private StockServiceGrpc.StockServiceStub stockAsync;

    /** Appel unaire : on appelle la methode distante comme une methode locale, et on attend la reponse. */
    @GetMapping("/stock/{reference}")
    public StockVu stock(@PathVariable String reference, @RequestParam(defaultValue = "1") int quantite) {
        ReponseStock reponse = stock.verifierStock(DemandeStock.newBuilder()
                .setReference(reference)
                .setQuantite(quantite)
                .build());
        return new StockVu(reponse.getReference(), reponse.getQuantiteDisponible(), reponse.getDisponible());
    }

    /** Flux serveur : l'appel renvoie un iterateur ; chaque next() attend le message suivant du serveur. */
    @GetMapping("/produits")
    public List<ProduitVu> produits(@RequestParam(defaultValue = "") String categorie) {
        Iterator<Produit> flux = stock.listerProduits(FiltreProduits.newBuilder().setCategorie(categorie).build());

        List<ProduitVu> recus = new ArrayList<>();
        while (flux.hasNext()) {
            Produit produit = flux.next();
            log.info("ListerProduits : recu {}", produit.getReference());
            recus.add(new ProduitVu(produit.getReference(), produit.getNom(), produit.getCategorie(), produit.getStock()));
        }
        log.info("ListerProduits : le serveur a termine, {} produits recus", recus.size());
        return recus;
    }

    /** Flux client : on envoie les comptages un par un, puis on signale la fin ; le bilan arrive alors. */
    @PostMapping("/inventaire")
    public BilanVu inventaire(@RequestBody List<ComptageEnvoye> comptages) throws Exception {
        CompletableFuture<BilanInventaire> bilanRecu = new CompletableFuture<>();

        // 1. On ouvre l'appel en donnant l'objet qui recevra la reponse du serveur
        StreamObserver<Comptage> envoi = stockAsync.enregistrerInventaire(new StreamObserver<>() {
            @Override
            public void onNext(BilanInventaire bilan) {
                bilanRecu.complete(bilan);
            }

            @Override
            public void onError(Throwable erreur) {
                bilanRecu.completeExceptionally(erreur);
            }

            @Override
            public void onCompleted() {
            }
        });

        // 2. On envoie les messages
        for (ComptageEnvoye comptage : comptages) {
            log.info("EnregistrerInventaire : envoi de {} = {}", comptage.reference(), comptage.quantiteComptee());
            envoi.onNext(Comptage.newBuilder()
                    .setReference(comptage.reference())
                    .setQuantiteComptee(comptage.quantiteComptee())
                    .build());
        }

        // 3. On dit au serveur qu'on a fini, et on attend sa reponse
        envoi.onCompleted();
        BilanInventaire bilan = bilanRecu.get(10, TimeUnit.SECONDS);
        return new BilanVu(bilan.getReferencesComptees(), bilan.getEcarts(), bilan.getReferencesEnEcartList());
    }

    /** Flux bidirectionnel : on envoie des demandes pendant que les reponses arrivent. */
    @PostMapping("/reservations")
    public List<ReservationVue> reserver(@RequestBody List<ReservationDemandee> demandes) throws Exception {
        List<ReservationVue> reponses = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch termine = new CountDownLatch(1);

        StreamObserver<DemandeReservation> envoi = stockAsync.reserverEnDirect(new StreamObserver<>() {
            @Override
            public void onNext(ReponseReservation reponse) {
                log.info("ReserverEnDirect : <- reponse pour {} : {}", reponse.getReference(),
                        reponse.getAcceptee() ? "acceptee" : "refusee");
                reponses.add(new ReservationVue(reponse.getReference(), reponse.getAcceptee(),
                        reponse.getStockRestant(), reponse.getMotif()));
            }

            @Override
            public void onError(Throwable erreur) {
                termine.countDown();
            }

            @Override
            public void onCompleted() {
                termine.countDown();
            }
        });

        for (ReservationDemandee demande : demandes) {
            log.info("ReserverEnDirect : -> demande de {} x {}", demande.quantite(), demande.reference());
            envoi.onNext(DemandeReservation.newBuilder()
                    .setReference(demande.reference())
                    .setQuantite(demande.quantite())
                    .build());
            Thread.sleep(300);   // pour voir les reponses arriver entre deux demandes
        }
        envoi.onCompleted();
        termine.await(10, TimeUnit.SECONDS);
        return reponses;
    }
}
