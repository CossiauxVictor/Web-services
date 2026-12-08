package fr.ynov.shop.order;

import fr.ynov.shop.catalog.v1.CatalogServiceGrpc;
import fr.ynov.shop.catalog.v1.Category;
import fr.ynov.shop.catalog.v1.GetProductRequest;
import fr.ynov.shop.catalog.v1.GetProductResponse;
import fr.ynov.shop.catalog.v1.Product;
import fr.ynov.shop.common.v1.Money;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/** Faux catalogue servi dans le meme serveur in-process que order-service. Pilotable depuis les tests. */
class FakeCatalogService extends CatalogServiceGrpc.CatalogServiceImplBase {

    private static final Map<String, Product> PRODUCTS = Map.of(
            "BOOK-001", product("BOOK-001", "Clean Architecture", Category.CATEGORY_BOOK, 3290),
            "BOOK-002", product("BOOK-002", "Designing Data-Intensive Applications", Category.CATEGORY_BOOK, 4590),
            "ELEC-001", product("ELEC-001", "Clavier mécanique", Category.CATEGORY_ELECTRONICS, 8990),
            "ELEC-002", product("ELEC-002", "Souris sans fil", Category.CATEGORY_ELECTRONICS, 2990),
            "CLOT-001", product("CLOT-001", "Sweat gRPC", Category.CATEGORY_CLOTHING, 3900));

    volatile Duration latency = Duration.ZERO;
    volatile Status forcedError;
    /** Nombre de prochains appels qui echoueront en UNAVAILABLE (simule un service qui redemarre). */
    final AtomicInteger unavailableCalls = new AtomicInteger();
    final AtomicInteger calls = new AtomicInteger();

    void reset() {
        latency = Duration.ZERO;
        forcedError = null;
        unavailableCalls.set(0);
        calls.set(0);
    }

    @Override
    public void getProduct(GetProductRequest request, StreamObserver<GetProductResponse> responseObserver) {
        calls.incrementAndGet();
        if (!latency.isZero()) {
            try {
                Thread.sleep(latency);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        if (unavailableCalls.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
            responseObserver.onError(Status.UNAVAILABLE.withDescription("redemarrage").asRuntimeException());
            return;
        }
        if (forcedError != null) {
            responseObserver.onError(forcedError.asRuntimeException());
            return;
        }
        Product product = PRODUCTS.get(request.getSku());
        if (product == null) {
            responseObserver.onError(Status.NOT_FOUND.withDescription("Produit inconnu : " + request.getSku())
                    .asRuntimeException());
            return;
        }
        responseObserver.onNext(GetProductResponse.newBuilder().setProduct(product).build());
        responseObserver.onCompleted();
    }

    private static Product product(String sku, String name, Category category, long cents) {
        return Product.newBuilder()
                .setSku(sku)
                .setName(name)
                .setCategory(category)
                .setPrice(Money.newBuilder().setCurrencyCode("EUR").setAmountMinor(cents))
                .build();
    }
}
