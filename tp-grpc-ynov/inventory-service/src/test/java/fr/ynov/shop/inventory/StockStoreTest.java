package fr.ynov.shop.inventory;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StockStoreTest {

    @Test
    void concurrentReservations_onlyAsManyAsStock() throws InterruptedException {
        StockStore store = new StockStore();
        AtomicInteger accepted = new AtomicInteger();

        try (ExecutorService pool = Executors.newFixedThreadPool(16)) {
            for (int i = 0; i < 1_000; i++) {
                pool.submit(() -> {
                    try {
                        store.reserve("CLOT-001", 1);
                        accepted.incrementAndGet();
                    } catch (InsufficientStockException ignored) {
                        // attendu une fois le stock epuise
                    }
                });
            }
            pool.shutdown();
            assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }

        assertThat(accepted).hasValue(20);
        assertThat(store.available("CLOT-001")).isZero();
    }

    @Test
    void restock_overflow_changesNothing() {
        StockStore store = new StockStore();

        assertThatThrownBy(() -> store.restock(List.of(
                new StockStore.RestockLine("BOOK-001", 5),
                new StockStore.RestockLine("BOOK-001", Integer.MAX_VALUE))))
                .isInstanceOf(ArithmeticException.class);

        assertThat(store.available("BOOK-001")).isEqualTo(10);
    }
}
