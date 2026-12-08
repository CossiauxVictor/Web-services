package fr.ynov.shop.order;

import fr.ynov.shop.order.v1.CreateOrderRequest;
import fr.ynov.shop.order.v1.GetOrderRequest;
import fr.ynov.shop.order.v1.Order;
import fr.ynov.shop.order.v1.OrderItem;
import fr.ynov.shop.order.v1.OrderLine;
import fr.ynov.shop.order.v1.OrderServiceGrpc;
import fr.ynov.shop.order.v1.OrderStatus;
import fr.ynov.shop.order.v1.PlaceOrdersRequest;
import fr.ynov.shop.order.v1.PlaceOrdersResponse;
import io.grpc.ManagedChannel;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.grpc.test.autoconfigure.AutoConfigureTestGrpcTransport;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.grpc.client.GrpcChannelFactory;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * order-service teste seul : catalog et inventory sont remplaces par des faux services in-process.
 * La deadline vers les autres services est reduite a 500 ms pour garder des tests rapides.
 */
@SpringBootTest(properties = "order.downstream-timeout=500ms")
@AutoConfigureTestGrpcTransport
@Import(FakeDownstreamConfig.class)
class OrderGrpcServiceTest {

    @Autowired
    private GrpcChannelFactory channels;
    @Autowired
    private FakeCatalogService catalog;
    @Autowired
    private FakeInventoryService inventory;

    private OrderServiceGrpc.OrderServiceBlockingStub orders;
    private OrderServiceGrpc.OrderServiceStub ordersAsync;

    @BeforeEach
    void setUp() {
        catalog.reset();
        inventory.reset();
        ManagedChannel channel = channels.createChannel("order");
        orders = OrderServiceGrpc.newBlockingStub(channel).withDeadlineAfter(10, TimeUnit.SECONDS);
        ordersAsync = OrderServiceGrpc.newStub(channel).withDeadlineAfter(10, TimeUnit.SECONDS);
    }

    // --- CreateOrder : cas nominal ----------------------------------------------------------

    @Test
    void createOrder_computesAmountsAndReservesStock() {
        Order order = create(order("alice", item("BOOK-001", 2), item("ELEC-001", 1)));

        assertThat(order.getId()).isNotBlank();
        assertThat(order.getCustomerId()).isEqualTo("alice");
        assertThat(order.getStatus()).isEqualTo(OrderStatus.ORDER_STATUS_CONFIRMED);
        assertThat(order.hasCreatedAt()).isTrue();
        assertThat(order.getTotal().getAmountMinor()).isEqualTo(15570L);   // 2 x 32,90 + 89,90
        assertThat(order.getTotal().getCurrencyCode()).isEqualTo("EUR");
        assertThat(order.getLinesList())
                .extracting(OrderLine::getSku, OrderLine::getProductName, OrderLine::getQuantity,
                        l -> l.getUnitPrice().getAmountMinor(), l -> l.getLineTotal().getAmountMinor())
                .containsExactly(
                        tuple("BOOK-001", "Clean Architecture", 2, 3290L, 6580L),
                        tuple("ELEC-001", "Clavier mécanique", 1, 8990L, 8990L));
        assertThat(order.getLinesList()).allSatisfy(line -> assertThat(line.getReservationId()).isNotBlank());
        assertThat(inventory.stockOf("BOOK-001")).isEqualTo(8);
        assertThat(inventory.stockOf("ELEC-001")).isEqualTo(4);
    }

    @Test
    void getOrder_returnsTheSameOrder() {
        Order created = create(order("alice", item("BOOK-001", 2), item("ELEC-001", 1)));

        Order read = orders.getOrder(GetOrderRequest.newBuilder().setOrderId(created.getId()).build()).getOrder();

        assertThat(read).isEqualTo(created);
    }

    @Test
    void getOrder_unknownOrEmptyId() {
        assertError(() -> orders.getOrder(GetOrderRequest.newBuilder().setOrderId("nope").build()),
                Status.Code.NOT_FOUND, "order-service");
        assertError(() -> orders.getOrder(GetOrderRequest.newBuilder().setOrderId(" ").build()),
                Status.Code.INVALID_ARGUMENT, "order-service");
    }

    // --- CreateOrder : validation -----------------------------------------------------------

    @Test
    void createOrder_withoutLines_isInvalidArgument() {
        assertError(() -> create(order("alice")), Status.Code.INVALID_ARGUMENT, "order-service");
        assertThat(catalog.calls).hasValue(0);
    }

    @Test
    void createOrder_incoherentLines_areInvalidArgument() {
        assertError(() -> create(order("alice", item("BOOK-001", 0))), Status.Code.INVALID_ARGUMENT, "order-service");
        assertError(() -> create(order("alice", item("BOOK-001", -2))), Status.Code.INVALID_ARGUMENT, "order-service");
        assertError(() -> create(order("alice", item("", 1))), Status.Code.INVALID_ARGUMENT, "order-service");
        assertError(() -> create(order("", item("BOOK-001", 1))), Status.Code.INVALID_ARGUMENT, "order-service");
        assertThat(inventory.reserveCalls()).isZero();
    }

    // --- Erreurs venant des autres services -------------------------------------------------

    @Test
    void createOrder_unknownProduct_isNotFoundFromCatalog_andNothingReserved() {
        assertError(() -> create(order("alice", item("BOOK-001", 1), item("NOPE-404", 1))),
                Status.Code.NOT_FOUND, "catalog-service");

        assertThat(inventory.reserveCalls()).isZero();
        assertThat(inventory.stockOf("BOOK-001")).isEqualTo(10);
    }

    @Test
    void createOrder_oneLineCannotBeServed_reservesNothing() {
        // BOOK-001 est reservable, BOOK-002 n'a que 3 unites
        assertError(() -> create(order("alice", item("BOOK-001", 1), item("BOOK-002", 5))),
                Status.Code.FAILED_PRECONDITION, "inventory-service");

        assertThat(inventory.stockOf("BOOK-001")).isEqualTo(10);
        assertThat(inventory.stockOf("BOOK-002")).isEqualTo(3);
        assertThat(inventory.activeReservations()).isZero();
    }

    @Test
    void createOrder_sameSkuOnTwoLines_cannotOverbook() {
        assertError(() -> create(order("alice", item("BOOK-002", 2), item("BOOK-002", 2))),
                Status.Code.FAILED_PRECONDITION, "inventory-service");

        assertThat(inventory.stockOf("BOOK-002")).isEqualTo(3);
    }

    @Test
    void createOrder_catalogUnavailable_isUnavailable() {
        catalog.forcedError = Status.UNAVAILABLE.withDescription("catalogue arrete");

        assertError(() -> create(order("alice", item("BOOK-001", 1))), Status.Code.UNAVAILABLE, "catalog-service");
        assertThat(inventory.reserveCalls()).isZero();
    }

    @Test
    void createOrder_catalogJustRestarted_readIsRetriedOnce() {
        catalog.unavailableCalls.set(1);

        Order order = create(order("alice", item("BOOK-001", 1)));

        assertThat(order.getTotal().getAmountMinor()).isEqualTo(3290L);
        assertThat(catalog.calls).hasValue(2);
    }

    @Test
    void createOrder_inventoryUnavailable_reservationIsNotReplayed_andPreviousLinesReleased() {
        inventory.makeUnavailableFor("CLOT-001");

        // BOOK-001 est reserve, puis la reservation de CLOT-001 echoue
        assertError(() -> create(order("alice", item("BOOK-001", 1), item("CLOT-001", 1))),
                Status.Code.UNAVAILABLE, "inventory-service");

        assertThat(inventory.reserveCalls()).isEqualTo(2);   // une par ligne, aucune rejouee
        assertThat(inventory.stockOf("BOOK-001")).isEqualTo(10);
        assertThat(inventory.activeReservations()).isZero();
    }

    @Test
    void createOrder_slowCatalog_isDeadlineExceeded_withoutWaitingForTheCatalog() {
        catalog.latency = Duration.ofSeconds(2);   // > order.downstream-timeout (500 ms)

        long start = System.nanoTime();
        assertError(() -> create(order("alice", item("BOOK-001", 1))), Status.Code.DEADLINE_EXCEEDED,
                "catalog-service");
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

        assertThat(elapsedMs).isBetween(400L, 1_500L);
        assertThat(inventory.reserveCalls()).isZero();
    }

    // --- PlaceOrders : flux bidirectionnel --------------------------------------------------

    @Test
    void placeOrders_eachOrderGetsItsResult_inOrder_andAFailureDoesNotStopTheStream() throws Exception {
        List<PlaceOrdersResponse> results = placeOrders(List.of(
                batch("1", order("alice", item("CLOT-001", 2))),
                batch("2", order("bob", item("NOPE-404", 1))),
                batch("3", order("carol", item("BOOK-001", 1)))));

        assertThat(results).extracting(PlaceOrdersResponse::getCorrelationId).containsExactly("1", "2", "3");
        assertThat(results).extracting(PlaceOrdersResponse::getResultCase).containsExactly(
                PlaceOrdersResponse.ResultCase.ORDER,
                PlaceOrdersResponse.ResultCase.ERROR,
                PlaceOrdersResponse.ResultCase.ORDER);
        assertThat(results.get(0).getOrder().getTotal().getAmountMinor()).isEqualTo(7800L);
        assertThat(results.get(1).getError().getCode()).isEqualTo("NOT_FOUND");
        assertThat(results.get(1).getError().getSource()).isEqualTo("catalog-service");
        assertThat(results.get(2).getOrder().getCustomerId()).isEqualTo("carol");
    }

    @Test
    void placeOrders_resultIsSentBeforeTheNextOrderArrives() throws Exception {
        CompletableFuture<PlaceOrdersResponse> first = new CompletableFuture<>();
        CompletableFuture<Void> done = new CompletableFuture<>();
        StreamObserver<PlaceOrdersRequest> stream = ordersAsync.placeOrders(new StreamObserver<>() {
            @Override
            public void onNext(PlaceOrdersResponse value) {
                first.complete(value);
            }

            @Override
            public void onError(Throwable t) {
                done.completeExceptionally(t);
            }

            @Override
            public void onCompleted() {
                done.complete(null);
            }
        });

        stream.onNext(batch("solo", order("alice", item("BOOK-001", 1))));
        // le flux est toujours ouvert : le resultat doit pourtant deja arriver
        assertThat(first.get(5, TimeUnit.SECONDS).getCorrelationId()).isEqualTo("solo");

        stream.onCompleted();
        done.get(5, TimeUnit.SECONDS);
    }

    @Test
    void placeOrders_messageWithoutOrder_isAnError() throws Exception {
        List<PlaceOrdersResponse> results = placeOrders(List.of(
                PlaceOrdersRequest.newBuilder().setCorrelationId("empty").build()));

        assertThat(results).singleElement().satisfies(r -> {
            assertThat(r.getResultCase()).isEqualTo(PlaceOrdersResponse.ResultCase.ERROR);
            assertThat(r.getError().getCode()).isEqualTo("INVALID_ARGUMENT");
        });
    }

    // --- outils -----------------------------------------------------------------------------

    private Order create(CreateOrderRequest request) {
        return orders.createOrder(request).getOrder();
    }

    private List<PlaceOrdersResponse> placeOrders(List<PlaceOrdersRequest> requests) throws Exception {
        List<PlaceOrdersResponse> results = new ArrayList<>();
        CompletableFuture<Void> done = new CompletableFuture<>();
        StreamObserver<PlaceOrdersRequest> stream = ordersAsync.placeOrders(new StreamObserver<>() {
            @Override
            public void onNext(PlaceOrdersResponse value) {
                synchronized (results) {
                    results.add(value);
                }
            }

            @Override
            public void onError(Throwable t) {
                done.completeExceptionally(t);
            }

            @Override
            public void onCompleted() {
                done.complete(null);
            }
        });
        requests.forEach(stream::onNext);
        stream.onCompleted();
        done.get(10, TimeUnit.SECONDS);
        return results;
    }

    private static CreateOrderRequest order(String customer, OrderItem... items) {
        return CreateOrderRequest.newBuilder().setCustomerId(customer).addAllItems(List.of(items)).build();
    }

    private static OrderItem item(String sku, int quantity) {
        return OrderItem.newBuilder().setSku(sku).setQuantity(quantity).build();
    }

    private static PlaceOrdersRequest batch(String correlationId, CreateOrderRequest order) {
        return PlaceOrdersRequest.newBuilder().setCorrelationId(correlationId).setOrder(order).build();
    }

    private static void assertError(Runnable call, Status.Code code, String source) {
        assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(StatusRuntimeException.class, e -> {
                    assertThat(e.getStatus().getCode()).isEqualTo(code);
                    assertThat(e.getStatus().getDescription()).startsWith("[" + source + "]");
                    assertThat(e.getTrailers()).isNotNull();
                    assertThat(e.getTrailers().get(OrderException.ERROR_SOURCE_KEY)).isEqualTo(source);
                });
    }
}
