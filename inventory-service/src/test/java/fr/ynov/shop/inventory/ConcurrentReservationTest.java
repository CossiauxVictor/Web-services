package fr.ynov.shop.inventory;

import fr.ynov.shop.inventory.v1.GetStockRequest;
import fr.ynov.shop.inventory.v1.InventoryServiceGrpc;
import fr.ynov.shop.inventory.v1.ReserveStockRequest;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.grpc.test.autoconfigure.AutoConfigureTestGrpcTransport;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.grpc.client.GrpcChannelFactory;
import org.springframework.test.annotation.DirtiesContext;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@AutoConfigureTestGrpcTransport
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class ConcurrentReservationTest {

    @Autowired
    private GrpcChannelFactory channels;

    @Test
    void simultaneousReservations_neverMakeStockNegative() throws Exception {
        InventoryServiceGrpc.InventoryServiceBlockingStub inventory =
                InventoryServiceGrpc.newBlockingStub(channels.createChannel("inventory"));
        int clients = 50;
        CountDownLatch go = new CountDownLatch(1);
        List<Callable<Status.Code>> calls = new ArrayList<>();
        for (int i = 0; i < clients; i++) {
            calls.add(() -> {
                go.await();
                try {
                    // BOOK-002 : 3 en stock, 50 clients en veulent 1 chacun en meme temps
                    inventory.withDeadlineAfter(10, TimeUnit.SECONDS).reserveStock(
                            ReserveStockRequest.newBuilder().setSku("BOOK-002").setQuantity(1).build());
                    return Status.Code.OK;
                } catch (StatusRuntimeException e) {
                    return e.getStatus().getCode();
                }
            });
        }

        List<Status.Code> results = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(clients)) {
            List<Future<Status.Code>> futures = calls.stream().map(pool::submit).toList();
            go.countDown();
            for (Future<Status.Code> future : futures) {
                results.add(future.get(15, TimeUnit.SECONDS));
            }
        }

        assertThat(results).filteredOn(code -> code == Status.Code.OK).hasSize(3);
        assertThat(results).filteredOn(code -> code == Status.Code.FAILED_PRECONDITION).hasSize(clients - 3);
        assertThat(inventory.getStock(GetStockRequest.newBuilder().setSku("BOOK-002").build()).getAvailableQuantity())
                .isZero();
    }
}
