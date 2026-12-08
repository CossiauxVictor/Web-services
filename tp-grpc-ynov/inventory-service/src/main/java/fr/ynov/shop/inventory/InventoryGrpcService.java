package fr.ynov.shop.inventory;

import fr.ynov.shop.inventory.v1.GetStockRequest;
import fr.ynov.shop.inventory.v1.GetStockResponse;
import fr.ynov.shop.inventory.v1.InventoryServiceGrpc;
import fr.ynov.shop.inventory.v1.ReleaseReservationRequest;
import fr.ynov.shop.inventory.v1.ReleaseReservationResponse;
import fr.ynov.shop.inventory.v1.ReserveStockRequest;
import fr.ynov.shop.inventory.v1.ReserveStockResponse;
import fr.ynov.shop.inventory.v1.RestockRequest;
import fr.ynov.shop.inventory.v1.RestockResponse;
import fr.ynov.shop.inventory.v1.StockLevel;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.grpc.server.service.GrpcService;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@GrpcService
public class InventoryGrpcService extends InventoryServiceGrpc.InventoryServiceImplBase {

    private static final Logger log = LoggerFactory.getLogger(InventoryGrpcService.class);

    private final StockStore store;

    public InventoryGrpcService(StockStore store) {
        this.store = store;
    }

    @Override
    public void getStock(GetStockRequest request, StreamObserver<GetStockResponse> responseObserver) {
        String sku = request.getSku().trim();
        responseObserver.onNext(GetStockResponse.newBuilder()
                .setSku(sku)
                .setAvailableQuantity(store.available(sku))
                .build());
        responseObserver.onCompleted();
    }

    @Override
    public void reserveStock(ReserveStockRequest request, StreamObserver<ReserveStockResponse> responseObserver) {
        String sku = request.getSku().trim();
        if (sku.isEmpty()) {
            responseObserver.onError(invalid("La reference (sku) est obligatoire"));
            return;
        }
        if (request.getQuantity() <= 0) {
            responseObserver.onError(invalid("La quantite doit etre strictement positive (recu : "
                    + request.getQuantity() + ")"));
            return;
        }
        StockStore.ReservationResult result;
        try {
            result = store.reserve(sku, request.getQuantity());
        } catch (InsufficientStockException e) {
            responseObserver.onError(Status.FAILED_PRECONDITION.withDescription(e.getMessage()).asRuntimeException());
            return;
        }
        log.info("Reservation {} : {} x {}, reste {}", result.reservation().id(), request.getQuantity(), sku,
                result.remaining());
        responseObserver.onNext(ReserveStockResponse.newBuilder()
                .setReservationId(result.reservation().id())
                .setSku(sku)
                .setReservedQuantity(request.getQuantity())
                .setRemainingQuantity(result.remaining())
                .build());
        responseObserver.onCompleted();
    }

    @Override
    public void releaseReservation(ReleaseReservationRequest request,
                                   StreamObserver<ReleaseReservationResponse> responseObserver) {
        String reservationId = request.getReservationId().trim();
        if (reservationId.isEmpty()) {
            responseObserver.onError(invalid("L'identifiant de reservation est obligatoire"));
            return;
        }
        StockStore.ReleaseResult result;
        try {
            result = store.release(reservationId);
        } catch (UnknownReservationException e) {
            responseObserver.onError(Status.NOT_FOUND.withDescription(e.getMessage()).asRuntimeException());
            return;
        }
        if (result.released()) {
            log.info("Reservation {} annulee : {} x {} remis en stock", reservationId,
                    result.reservation().quantity(), result.reservation().sku());
        }
        responseObserver.onNext(ReleaseReservationResponse.newBuilder()
                .setReservationId(reservationId)
                .setSku(result.reservation().sku())
                .setRemainingQuantity(result.remaining())
                .setReleased(result.released())
                .build());
        responseObserver.onCompleted();
    }

    /**
     * Flux client. Les lignes sont gardees en memoire et appliquees ensemble a la fin du flux :
     * un flux interrompu ou contenant une ligne invalide ne modifie pas le stock.
     */
    @Override
    public StreamObserver<RestockRequest> restock(StreamObserver<RestockResponse> responseObserver) {
        return new StreamObserver<>() {

            private final List<StockStore.RestockLine> lines = new ArrayList<>();
            private long totalUnits;
            private boolean failed;

            @Override
            public void onNext(RestockRequest line) {
                if (failed) {
                    return;
                }
                String sku = line.getSku().trim();
                String error = null;
                if (sku.isEmpty()) {
                    error = "Ligne " + (lines.size() + 1) + " : la reference (sku) est obligatoire";
                } else if (line.getQuantity() <= 0) {
                    error = "Ligne " + (lines.size() + 1) + " : la quantite doit etre strictement positive (recu : "
                            + line.getQuantity() + ")";
                }
                if (error != null) {
                    fail(error);
                    return;
                }
                lines.add(new StockStore.RestockLine(sku, line.getQuantity()));
                totalUnits += line.getQuantity();
            }

            @Override
            public void onError(Throwable t) {
                // le client a abandonne : rien n'a ete applique, rien a defaire
                log.warn("Reapprovisionnement interrompu par le client ({} ligne(s) ignoree(s)) : {}",
                        lines.size(), Status.fromThrowable(t).getCode());
            }

            @Override
            public void onCompleted() {
                if (failed) {
                    return;
                }
                if (totalUnits > Integer.MAX_VALUE) {
                    fail("Quantite totale trop grande : " + totalUnits);
                    return;
                }
                Map<String, Integer> levels;
                try {
                    levels = store.restock(lines);
                } catch (ArithmeticException e) {
                    fail("Le niveau de stock depasserait la capacite maximale");
                    return;
                }
                RestockResponse.Builder response = RestockResponse.newBuilder()
                        .setLineCount(lines.size())
                        .setTotalUnits((int) totalUnits);
                levels.forEach((sku, quantity) ->
                        response.addLevels(StockLevel.newBuilder().setSku(sku).setQuantity(quantity)));
                log.info("Reapprovisionnement : {} ligne(s), {} unite(s), niveaux {}", lines.size(), totalUnits, levels);
                responseObserver.onNext(response.build());
                responseObserver.onCompleted();
            }

            private void fail(String message) {
                failed = true;
                lines.clear();
                responseObserver.onError(invalid(message));
            }
        };
    }

    private static RuntimeException invalid(String message) {
        return Status.INVALID_ARGUMENT.withDescription(message).asRuntimeException();
    }
}
