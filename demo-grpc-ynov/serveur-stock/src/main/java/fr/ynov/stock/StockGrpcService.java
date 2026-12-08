package fr.ynov.stock;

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
import net.devh.boot.grpc.server.service.GrpcService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/**
 * L'implementation du service decrit dans stock.proto.
 * StockServiceImplBase est une classe generee : elle contient une methode par rpc.
 */
@GrpcService
public class StockGrpcService extends StockServiceGrpc.StockServiceImplBase {

    private static final Logger log = LoggerFactory.getLogger(StockGrpcService.class);

    private final Entrepot entrepot;

    public StockGrpcService(Entrepot entrepot) {
        this.entrepot = entrepot;
    }

    /** Appel unaire : une demande arrive, on envoie une reponse, puis on termine. */
    @Override
    public void verifierStock(DemandeStock demande, StreamObserver<ReponseStock> reponse) {
        int enStock = entrepot.stock(demande.getReference());
        boolean disponible = enStock >= demande.getQuantite();
        log.info("VerifierStock : {} x {} demandes, {} en stock", demande.getQuantite(), demande.getReference(), enStock);

        reponse.onNext(ReponseStock.newBuilder()
                .setReference(demande.getReference())
                .setQuantiteDisponible(enStock)
                .setDisponible(disponible)
                .build());
        reponse.onCompleted();
    }

    /** Flux serveur : une demande arrive, on envoie plusieurs reponses, une par une, puis on termine. */
    @Override
    public void listerProduits(FiltreProduits filtre, StreamObserver<Produit> reponse) {
        for (Entrepot.Article article : entrepot.articles()) {
            if (!filtre.getCategorie().isEmpty() && !filtre.getCategorie().equals(article.categorie())) {
                continue;
            }
            attendre(500);   // pour voir les produits arriver un par un
            log.info("ListerProduits : envoi de {}", article.reference());
            reponse.onNext(Produit.newBuilder()
                    .setReference(article.reference())
                    .setNom(article.nom())
                    .setCategorie(article.categorie())
                    .setStock(entrepot.stock(article.reference()))
                    .build());
        }
        reponse.onCompleted();
    }

    /**
     * Flux client : le client envoie plusieurs messages, on repond une seule fois, a la fin.
     * On renvoie un objet qui sera appele a chaque message recu.
     */
    @Override
    public StreamObserver<Comptage> enregistrerInventaire(StreamObserver<BilanInventaire> reponse) {
        return new StreamObserver<>() {
            private int comptees = 0;
            private final List<String> enEcart = new ArrayList<>();

            @Override
            public void onNext(Comptage comptage) {
                int enStock = entrepot.stock(comptage.getReference());
                log.info("EnregistrerInventaire : recu {} = {} (stock connu : {})",
                        comptage.getReference(), comptage.getQuantiteComptee(), enStock);
                comptees++;
                if (comptage.getQuantiteComptee() != enStock) {
                    enEcart.add(comptage.getReference());
                }
            }

            @Override
            public void onError(Throwable erreur) {
                log.warn("EnregistrerInventaire : le client a interrompu l'envoi");
            }

            @Override
            public void onCompleted() {
                log.info("EnregistrerInventaire : le client a fini, envoi du bilan");
                reponse.onNext(BilanInventaire.newBuilder()
                        .setReferencesComptees(comptees)
                        .setEcarts(enEcart.size())
                        .addAllReferencesEnEcart(enEcart)
                        .build());
                reponse.onCompleted();
            }
        };
    }

    /** Flux bidirectionnel : a chaque demande recue, on repond tout de suite, sans attendre la suivante. */
    @Override
    public StreamObserver<DemandeReservation> reserverEnDirect(StreamObserver<ReponseReservation> reponse) {
        return new StreamObserver<>() {

            @Override
            public void onNext(DemandeReservation demande) {
                boolean acceptee = entrepot.reserver(demande.getReference(), demande.getQuantite());
                int restant = entrepot.stock(demande.getReference());
                log.info("ReserverEnDirect : {} x {} -> {} (reste {})", demande.getQuantite(), demande.getReference(),
                        acceptee ? "acceptee" : "refusee", restant);
                reponse.onNext(ReponseReservation.newBuilder()
                        .setReference(demande.getReference())
                        .setAcceptee(acceptee)
                        .setStockRestant(restant)
                        .setMotif(acceptee ? "" : "stock insuffisant")
                        .build());
            }

            @Override
            public void onError(Throwable erreur) {
                log.warn("ReserverEnDirect : le client a interrompu l'echange");
            }

            @Override
            public void onCompleted() {
                reponse.onCompleted();
            }
        };
    }

    private static void attendre(long ms) {
        if (ms <= 0) {
            return;
        }
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
