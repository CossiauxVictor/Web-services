package fr.ynov.shop.catalog;

import fr.ynov.shop.catalog.v1.CatalogServiceGrpc;
import fr.ynov.shop.catalog.v1.GetProductRequest;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.grpc.test.autoconfigure.AutoConfigureTestGrpcTransport;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.grpc.client.GrpcChannelFactory;

import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = "catalog.simulated-latency=500ms")
@AutoConfigureTestGrpcTransport
class SimulatedLatencyTest {

    @Autowired
    private GrpcChannelFactory channels;

    @Test
    void slowCatalog_clientDeadlineIsExceeded() {
        CatalogServiceGrpc.CatalogServiceBlockingStub catalog =
                CatalogServiceGrpc.newBlockingStub(channels.createChannel("catalog"));
        GetProductRequest request = GetProductRequest.newBuilder().setSku("BOOK-001").build();

        assertThatThrownBy(() -> catalog.withDeadlineAfter(100, TimeUnit.MILLISECONDS).getProduct(request))
                .isInstanceOfSatisfying(StatusRuntimeException.class,
                        e -> assertThat(e.getStatus().getCode()).isEqualTo(Status.Code.DEADLINE_EXCEEDED));

        // avec une deadline suffisante, l'appel aboutit
        assertThat(catalog.withDeadlineAfter(5, TimeUnit.SECONDS).getProduct(request).getProduct().getSku())
                .isEqualTo("BOOK-001");
    }
}
