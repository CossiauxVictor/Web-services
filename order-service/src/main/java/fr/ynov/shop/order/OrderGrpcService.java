package fr.ynov.shop.order;

import fr.ynov.shop.common.v1.Error;
import fr.ynov.shop.order.v1.CreateOrderRequest;
import fr.ynov.shop.order.v1.CreateOrderResponse;
import fr.ynov.shop.order.v1.GetOrderRequest;
import fr.ynov.shop.order.v1.GetOrderResponse;
import fr.ynov.shop.order.v1.OrderServiceGrpc;
import fr.ynov.shop.order.v1.PlaceOrdersRequest;
import fr.ynov.shop.order.v1.PlaceOrdersResponse;
import io.grpc.Status;
import io.grpc.stub.ServerCallStreamObserver;
import io.grpc.stub.StreamObserver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.grpc.server.service.GrpcService;

@GrpcService
public class OrderGrpcService extends OrderServiceGrpc.OrderServiceImplBase {

    private static final Logger log = LoggerFactory.getLogger(OrderGrpcService.class);

    private final OrderManager orders;

    public OrderGrpcService(OrderManager orders) {
        this.orders = orders;
    }

    @Override
    public void createOrder(CreateOrderRequest request, StreamObserver<CreateOrderResponse> responseObserver) {
        try {
            CreateOrderResponse response = CreateOrderResponse.newBuilder().setOrder(orders.create(request)).build();
            responseObserver.onNext(response);
            responseObserver.onCompleted();
        } catch (RuntimeException e) {
            responseObserver.onError(toOrderException(e).toStatusException());
        }
    }

    @Override
    public void getOrder(GetOrderRequest request, StreamObserver<GetOrderResponse> responseObserver) {
        try {
            GetOrderResponse response = GetOrderResponse.newBuilder().setOrder(orders.get(request.getOrderId())).build();
            responseObserver.onNext(response);
            responseObserver.onCompleted();
        } catch (RuntimeException e) {
            responseObserver.onError(toOrderException(e).toStatusException());
        }
    }

    /**
     * Flux bidirectionnel : chaque commande est traitee des sa reception et son resultat envoye aussitot.
     * Les messages entrants d'un meme appel arrivent un par un (jamais en parallele) : les resultats
     * partent donc dans l'ordre des commandes. Une commande en echec produit un resultat "error",
     * le flux continue.
     */
    @Override
    public StreamObserver<PlaceOrdersRequest> placeOrders(StreamObserver<PlaceOrdersResponse> responseObserver) {
        ServerCallStreamObserver<PlaceOrdersResponse> call =
                (ServerCallStreamObserver<PlaceOrdersResponse>) responseObserver;
        return new StreamObserver<>() {

            @Override
            public void onNext(PlaceOrdersRequest request) {
                PlaceOrdersResponse.Builder result = PlaceOrdersResponse.newBuilder()
                        .setCorrelationId(request.getCorrelationId());
                try {
                    if (!request.hasOrder()) {
                        throw OrderException.invalid("Le message ne contient pas de commande");
                    }
                    result.setOrder(orders.create(request.getOrder()));
                } catch (RuntimeException e) {
                    OrderException error = toOrderException(e);
                    result.setError(Error.newBuilder()
                            .setCode(error.code().name())
                            .setMessage(error.description())
                            .setSource(error.source()));
                }
                if (call.isCancelled()) {
                    // client parti entre-temps : la commande est creee mais on ne peut plus repondre
                    log.warn("PlaceOrders : client deconnecte, resultat {} non envoye", request.getCorrelationId());
                    return;
                }
                responseObserver.onNext(result.build());
            }

            @Override
            public void onError(Throwable t) {
                // le client a interrompu le flux : les commandes deja traitees restent valides
                log.warn("PlaceOrders interrompu par le client : {}", Status.fromThrowable(t).getCode());
            }

            @Override
            public void onCompleted() {
                responseObserver.onCompleted();
            }
        };
    }

    /** Toute erreur imprevue devient INTERNAL (et non UNKNOWN) et est journalisee. */
    private static OrderException toOrderException(RuntimeException e) {
        if (e instanceof OrderException orderException) {
            return orderException;
        }
        log.error("Erreur inattendue pendant le traitement d'une commande", e);
        return new OrderException(Status.Code.INTERNAL, OrderException.ORDER_SERVICE, "Erreur interne");
    }
}
