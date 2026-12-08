package fr.ynov.shop.inventory;

import fr.ynov.shop.inventory.v1.GetStockRequest;
import fr.ynov.shop.inventory.v1.InventoryServiceGrpc;
import fr.ynov.shop.inventory.v1.ReleaseReservationRequest;
import fr.ynov.shop.inventory.v1.ReleaseReservationResponse;
import fr.ynov.shop.inventory.v1.ReserveStockRequest;
import fr.ynov.shop.inventory.v1.ReserveStockResponse;
import fr.ynov.shop.inventory.v1.RestockRequest;
import fr.ynov.shop.inventory.v1.RestockResponse;
import fr.ynov.shop.inventory.v1.StockLevel;
import io.grpc.ManagedChannel;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.grpc.test.autoconfigure.AutoConfigureTestGrpcTransport;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.grpc.client.GrpcChannelFactory;
import org.springframework.test.annotation.DirtiesContext;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/** Le stock est modifie par les tests : un contexte neuf (stock initial) pour chaque test. */
@SpringBootTest
@AutoConfigureTestGrpcTransport
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class InventoryGrpcServiceTest {

    @Autowired
    private GrpcChannelFactory channels;

    private InventoryServiceGrpc.InventoryServiceBlockingStub inventory;
    private InventoryServiceGrpc.InventoryServiceStub inventoryAsync;

    @BeforeEach
    void setUp() {
        ManagedChannel channel = channels.createChannel("inventory");
        inventory = InventoryServiceGrpc.newBlockingStub(channel).withDeadlineAfter(5, TimeUnit.SECONDS);
        inventoryAsync = InventoryServiceGrpc.newStub(channel).withDeadlineAfter(5, TimeUnit.SECONDS);
    }

    // --- GetStock ---------------------------------------------------------------------------

    @Test
    void getStock_knownSku() {
        assertThat(stockOf("BOOK-001")).isEqualTo(10);
        assertThat(stockOf("ELEC-002")).isZero();
    }

    @Test
    void getStock_unknownSku_isZero() {
        assertThat(stockOf("NOPE-404")).isZero();
    }

    // --- ReserveStock -----------------------------------------------------------------------

    @Test
    void reserve_decrementsStockAndReturnsReservationId() {
        ReserveStockResponse response = reserve("BOOK-001", 2);

        assertThat(response.getReservationId()).isNotBlank();
        assertThat(response.getReservedQuantity()).isEqualTo(2);
        assertThat(response.getRemainingQuantity()).isEqualTo(8);
        assertThat(stockOf("BOOK-001")).isEqualTo(8);
    }

    @Test
    void reserve_wholeStock_isAllowed() {
        assertThat(reserve("BOOK-002", 3).getRemainingQuantity()).isZero();
    }

    @Test
    void reserve_insufficientStock_isFailedPrecondition_andStockUnchanged() {
        assertStatus(() -> reserve("BOOK-002", 5), Status.Code.FAILED_PRECONDITION);
        assertStatus(() -> reserve("ELEC-002", 1), Status.Code.FAILED_PRECONDITION);
        assertThat(stockOf("BOOK-002")).isEqualTo(3);
    }

    @Test
    void reserve_unknownSku_isFailedPrecondition() {
        // reference inconnue = stock 0 : la demande est coherente mais ne peut pas etre servie
        assertStatus(() -> reserve("NOPE-404", 1), Status.Code.FAILED_PRECONDITION);
    }

    @Test
    void reserve_incoherentRequest_isInvalidArgument() {
        assertStatus(() -> reserve("", 1), Status.Code.INVALID_ARGUMENT);
        assertStatus(() -> reserve("BOOK-001", 0), Status.Code.INVALID_ARGUMENT);
        assertStatus(() -> reserve("BOOK-001", -3), Status.Code.INVALID_ARGUMENT);
        assertThat(stockOf("BOOK-001")).isEqualTo(10);
    }

    // --- ReleaseReservation -----------------------------------------------------------------

    @Test
    void release_putsQuantityBack_onlyOnce() {
        String reservationId = reserve("ELEC-001", 2).getReservationId();
        assertThat(stockOf("ELEC-001")).isEqualTo(3);

        ReleaseReservationResponse first = release(reservationId);
        ReleaseReservationResponse second = release(reservationId);

        assertThat(first.getReleased()).isTrue();
        assertThat(first.getRemainingQuantity()).isEqualTo(5);
        assertThat(second.getReleased()).isFalse();
        assertThat(stockOf("ELEC-001")).isEqualTo(5);
    }

    @Test
    void release_unknownReservation_isNotFound() {
        assertStatus(() -> release("does-not-exist"), Status.Code.NOT_FOUND);
        assertStatus(() -> release(""), Status.Code.INVALID_ARGUMENT);
    }

    // --- Restock (client streaming) ---------------------------------------------------------

    @Test
    void restock_returnsSummary_scenario3() throws Exception {
        RestockResponse summary = restock(List.of(
                line("ELEC-002", 5),
                line("ELEC-002", 3),
                line("NEW-001", 7)));

        assertThat(summary.getLineCount()).isEqualTo(3);
        assertThat(summary.getTotalUnits()).isEqualTo(15);
        assertThat(summary.getLevelsList())
                .extracting(StockLevel::getSku, StockLevel::getQuantity)
                .containsExactly(tuple("ELEC-002", 8), tuple("NEW-001", 7));
        assertThat(stockOf("ELEC-002")).isEqualTo(8);
        assertThat(stockOf("NEW-001")).isEqualTo(7);
    }

    @Test
    void restock_emptyStream_returnsEmptySummary() throws Exception {
        RestockResponse summary = restock(List.of());

        assertThat(summary.getLineCount()).isZero();
        assertThat(summary.getTotalUnits()).isZero();
        assertThat(summary.getLevelsList()).isEmpty();
    }

    @Test
    void restock_withInvalidLine_isInvalidArgument_andNothingApplied() {
        assertThatThrownBy(() -> restock(List.of(line("BOOK-001", 5), line("BOOK-002", -1), line("CLOT-001", 2))))
                .isInstanceOf(ExecutionException.class)
                .cause()
                .isInstanceOfSatisfying(StatusRuntimeException.class,
                        e -> assertThat(e.getStatus().getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT));

        assertThat(stockOf("BOOK-001")).isEqualTo(10);
        assertThat(stockOf("CLOT-001")).isEqualTo(20);
    }

    @Test
    void restock_cancelledByClient_appliesNothing() throws Exception {
        CompletableFuture<RestockResponse> result = new CompletableFuture<>();
        StreamObserver<RestockRequest> stream = inventoryAsync.restock(observer(result));
        stream.onNext(line("BOOK-001", 100));
        stream.onError(Status.CANCELLED.withDescription("abandon").asRuntimeException());

        assertThatThrownBy(() -> result.get(5, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class);
        Thread.sleep(200); // laisse le serveur traiter l'annulation
        assertThat(stockOf("BOOK-001")).isEqualTo(10);
    }

    // --- outils -----------------------------------------------------------------------------

    private int stockOf(String sku) {
        return inventory.getStock(GetStockRequest.newBuilder().setSku(sku).build()).getAvailableQuantity();
    }

    private ReserveStockResponse reserve(String sku, int quantity) {
        return inventory.reserveStock(ReserveStockRequest.newBuilder().setSku(sku).setQuantity(quantity).build());
    }

    private ReleaseReservationResponse release(String reservationId) {
        return inventory.releaseReservation(
                ReleaseReservationRequest.newBuilder().setReservationId(reservationId).build());
    }

    private RestockResponse restock(List<RestockRequest> lines) throws Exception {
        CompletableFuture<RestockResponse> result = new CompletableFuture<>();
        StreamObserver<RestockRequest> stream = inventoryAsync.restock(observer(result));
        lines.forEach(stream::onNext);
        stream.onCompleted();
        return result.get(5, TimeUnit.SECONDS);
    }

    private static StreamObserver<RestockResponse> observer(CompletableFuture<RestockResponse> result) {
        return new StreamObserver<>() {
            @Override
            public void onNext(RestockResponse value) {
                result.complete(value);
            }

            @Override
            public void onError(Throwable t) {
                result.completeExceptionally(t);
            }

            @Override
            public void onCompleted() {
                result.completeExceptionally(new IllegalStateException("flux termine sans reponse"));
            }
        };
    }

    private static RestockRequest line(String sku, int quantity) {
        return RestockRequest.newBuilder().setSku(sku).setQuantity(quantity).build();
    }

    private static void assertStatus(Runnable call, Status.Code expected) {
        assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(StatusRuntimeException.class,
                        e -> assertThat(e.getStatus().getCode()).isEqualTo(expected));
    }
}
