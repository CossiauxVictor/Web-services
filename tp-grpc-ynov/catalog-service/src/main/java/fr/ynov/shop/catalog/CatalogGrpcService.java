package fr.ynov.shop.catalog;

import fr.ynov.shop.catalog.v1.CatalogServiceGrpc;
import fr.ynov.shop.catalog.v1.Category;
import fr.ynov.shop.catalog.v1.GetProductRequest;
import fr.ynov.shop.catalog.v1.GetProductResponse;
import fr.ynov.shop.catalog.v1.ListProductsRequest;
import fr.ynov.shop.catalog.v1.ListProductsResponse;
import fr.ynov.shop.catalog.v1.Product;
import io.grpc.Status;
import io.grpc.stub.ServerCallStreamObserver;
import io.grpc.stub.StreamObserver;
import org.springframework.grpc.server.service.GrpcService;

@GrpcService
public class CatalogGrpcService extends CatalogServiceGrpc.CatalogServiceImplBase {

    private final ProductRepository repository;

    public CatalogGrpcService(ProductRepository repository) {
        this.repository = repository;
    }

    @Override
    public void getProduct(GetProductRequest request, StreamObserver<GetProductResponse> responseObserver) {
        String sku = request.getSku().trim();
        if (sku.isEmpty()) {
            responseObserver.onError(Status.INVALID_ARGUMENT
                    .withDescription("La reference produit (sku) est obligatoire")
                    .asRuntimeException());
            return;
        }
        // Pas de orElseThrow() : une exception non geree arriverait chez le client en UNKNOWN.
        repository.findBySku(sku).ifPresentOrElse(
                product -> {
                    responseObserver.onNext(GetProductResponse.newBuilder().setProduct(product).build());
                    responseObserver.onCompleted();
                },
                () -> responseObserver.onError(Status.NOT_FOUND
                        .withDescription("Produit inconnu : " + sku)
                        .asRuntimeException()));
    }

    @Override
    public void listProducts(ListProductsRequest request, StreamObserver<ListProductsResponse> responseObserver) {
        if (request.getCategory() == Category.UNRECOGNIZED) {
            responseObserver.onError(Status.INVALID_ARGUMENT
                    .withDescription("Categorie inconnue : " + request.getCategoryValue())
                    .asRuntimeException());
            return;
        }
        ServerCallStreamObserver<ListProductsResponse> call =
                (ServerCallStreamObserver<ListProductsResponse>) responseObserver;
        for (Product product : repository.findAll()) {
            if (call.isCancelled()) {
                // le client est parti (annulation, deadline) : inutile de continuer a envoyer
                return;
            }
            if (matches(product, request.getCategory())) {
                responseObserver.onNext(ListProductsResponse.newBuilder().setProduct(product).build());
            }
        }
        responseObserver.onCompleted();
    }

    private static boolean matches(Product product, Category filter) {
        return filter == Category.CATEGORY_UNSPECIFIED || product.getCategory() == filter;
    }
}
