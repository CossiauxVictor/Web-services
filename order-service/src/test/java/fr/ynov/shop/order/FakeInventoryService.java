package fr.ynov.shop.order;

import fr.ynov.shop.inventory.v1.GetStockRequest;
import fr.ynov.shop.inventory.v1.GetStockResponse;
import fr.ynov.shop.inventory.v1.InventoryServiceGrpc;
import fr.ynov.shop.inventory.v1.ReleaseReservationRequest;
import fr.ynov.shop.inventory.v1.ReleaseReservationResponse;
import fr.ynov.shop.inventory.v1.ReserveStockRequest;
import fr.ynov.shop.inventory.v1.ReserveStockResponse;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Faux stock, meme comportement que inventory-service pour ce dont order-service a besoin. */
class FakeInventoryService extends InventoryServiceGrpc.InventoryServiceImplBase {

    private record Reservation(String sku, int quantity) {
    }

    private final Map<String, Integer> stock = new HashMap<>();
    private final Map<String, Reservation> reservations = new HashMap<>();
    private int reserveCalls;
    private String unavailableSku;

    synchronized void reset() {
        stock.clear();
        stock.putAll(Map.of("BOOK-001", 10, "BOOK-002", 3, "ELEC-001", 5, "ELEC-002", 0, "CLOT-001", 20));
        reservations.clear();
        reserveCalls = 0;
        unavailableSku = null;
    }

    synchronized int stockOf(String sku) {
        return stock.getOrDefault(sku, 0);
    }

    /** Toute reservation de cette reference echouera en UNAVAILABLE. */
    synchronized void makeUnavailableFor(String sku) {
        unavailableSku = sku;
    }

    synchronized int reserveCalls() {
        return reserveCalls;
    }

    synchronized int activeReservations() {
        return reservations.size();
    }

    @Override
    public synchronized void getStock(GetStockRequest request, StreamObserver<GetStockResponse> responseObserver) {
        responseObserver.onNext(GetStockResponse.newBuilder()
                .setSku(request.getSku()).setAvailableQuantity(stockOf(request.getSku())).build());
        responseObserver.onCompleted();
    }

    @Override
    public synchronized void reserveStock(ReserveStockRequest request,
                                          StreamObserver<ReserveStockResponse> responseObserver) {
        reserveCalls++;
        if (request.getSku().equals(unavailableSku)) {
            responseObserver.onError(Status.UNAVAILABLE.withDescription("inventaire arrete").asRuntimeException());
            return;
        }
        int available = stockOf(request.getSku());
        if (request.getQuantity() > available) {
            responseObserver.onError(Status.FAILED_PRECONDITION
                    .withDescription("Stock insuffisant pour " + request.getSku()).asRuntimeException());
            return;
        }
        stock.put(request.getSku(), available - request.getQuantity());
        String id = UUID.randomUUID().toString();
        reservations.put(id, new Reservation(request.getSku(), request.getQuantity()));
        responseObserver.onNext(ReserveStockResponse.newBuilder()
                .setReservationId(id)
                .setSku(request.getSku())
                .setReservedQuantity(request.getQuantity())
                .setRemainingQuantity(available - request.getQuantity())
                .build());
        responseObserver.onCompleted();
    }

    @Override
    public synchronized void releaseReservation(ReleaseReservationRequest request,
                                                StreamObserver<ReleaseReservationResponse> responseObserver) {
        Reservation reservation = reservations.remove(request.getReservationId());
        if (reservation == null) {
            responseObserver.onError(Status.NOT_FOUND.asRuntimeException());
            return;
        }
        stock.merge(reservation.sku(), reservation.quantity(), Integer::sum);
        responseObserver.onNext(ReleaseReservationResponse.newBuilder()
                .setReservationId(request.getReservationId())
                .setSku(reservation.sku())
                .setRemainingQuantity(stockOf(reservation.sku()))
                .setReleased(true)
                .build());
        responseObserver.onCompleted();
    }
}
