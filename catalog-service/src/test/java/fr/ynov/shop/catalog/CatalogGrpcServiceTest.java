package fr.ynov.shop.catalog;

import fr.ynov.shop.catalog.v1.CatalogServiceGrpc;
import fr.ynov.shop.catalog.v1.Category;
import fr.ynov.shop.catalog.v1.GetProductRequest;
import fr.ynov.shop.catalog.v1.ListProductsRequest;
import fr.ynov.shop.catalog.v1.ListProductsResponse;
import fr.ynov.shop.catalog.v1.Product;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.grpc.test.autoconfigure.AutoConfigureTestGrpcTransport;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.grpc.client.GrpcChannelFactory;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tests d'integration : vrai contexte Spring, vrai serveur gRPC, mais transport "in-process"
 * (aucun port reseau ouvert).
 */
@SpringBootTest
@AutoConfigureTestGrpcTransport
@ExtendWith(OutputCaptureExtension.class)
class CatalogGrpcServiceTest {

    @Autowired
    private GrpcChannelFactory channels;

    private CatalogServiceGrpc.CatalogServiceBlockingStub catalog;

    @BeforeEach
    void setUp() {
        catalog = CatalogServiceGrpc.newBlockingStub(channels.createChannel("catalog"))
                .withDeadlineAfter(5, TimeUnit.SECONDS);
    }

    @Test
    void getProduct_returnsTheProduct() {
        Product product = catalog.getProduct(GetProductRequest.newBuilder().setSku("BOOK-001").build()).getProduct();

        assertThat(product.getSku()).isEqualTo("BOOK-001");
        assertThat(product.getName()).isEqualTo("Clean Architecture");
        assertThat(product.getCategory()).isEqualTo(Category.CATEGORY_BOOK);
        assertThat(product.getPrice().getCurrencyCode()).isEqualTo("EUR");
        assertThat(product.getPrice().getAmountMinor()).isEqualTo(3290L);
    }

    @Test
    void getProduct_unknownSku_isNotFound() {
        assertThatThrownBy(() -> catalog.getProduct(GetProductRequest.newBuilder().setSku("NOPE-404").build()))
                .isInstanceOfSatisfying(StatusRuntimeException.class,
                        e -> assertThat(e.getStatus().getCode()).isEqualTo(Status.Code.NOT_FOUND));
    }

    @Test
    void getProduct_emptySku_isInvalidArgument() {
        assertThatThrownBy(() -> catalog.getProduct(GetProductRequest.newBuilder().setSku("  ").build()))
                .isInstanceOfSatisfying(StatusRuntimeException.class,
                        e -> assertThat(e.getStatus().getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT));
    }

    @Test
    void listProducts_withoutFilter_streamsAllProducts() {
        assertThat(skus(catalog.listProducts(ListProductsRequest.getDefaultInstance())))
                .containsExactly("BOOK-001", "BOOK-002", "ELEC-001", "ELEC-002", "CLOT-001");
    }

    @Test
    void listProducts_books_streamsTwoProducts() {
        Iterator<ListProductsResponse> stream = catalog.listProducts(
                ListProductsRequest.newBuilder().setCategory(Category.CATEGORY_BOOK).build());

        assertThat(skus(stream)).containsExactly("BOOK-001", "BOOK-002");
    }

    @Test
    void listProducts_clothing_streamsOneProduct() {
        Iterator<ListProductsResponse> stream = catalog.listProducts(
                ListProductsRequest.newBuilder().setCategory(Category.CATEGORY_CLOTHING).build());

        assertThat(skus(stream)).containsExactly("CLOT-001");
    }

    @Test
    void listProducts_unknownCategoryValue_isInvalidArgument() {
        Iterator<ListProductsResponse> stream = catalog.listProducts(
                ListProductsRequest.newBuilder().setCategoryValue(42).build());

        assertThatThrownBy(stream::hasNext)
                .isInstanceOfSatisfying(StatusRuntimeException.class,
                        e -> assertThat(e.getStatus().getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT));
    }

    @Test
    void everyCallIsLoggedWithMethodCodeAndDuration(CapturedOutput output) {
        catalog.getProduct(GetProductRequest.newBuilder().setSku("ELEC-001").build());
        try {
            catalog.getProduct(GetProductRequest.newBuilder().setSku("UNKNOWN").build());
        } catch (StatusRuntimeException expected) {
            // erreur attendue, seule la trace nous interesse
        }

        assertThat(output.getOut())
                .containsPattern("shop\\.catalog\\.v1\\.CatalogService/GetProduct -> OK \\(\\d+ ms\\)")
                .containsPattern("shop\\.catalog\\.v1\\.CatalogService/GetProduct -> NOT_FOUND \\(\\d+ ms\\)");
    }

    private static List<String> skus(Iterator<ListProductsResponse> stream) {
        List<String> skus = new ArrayList<>();
        stream.forEachRemaining(response -> skus.add(response.getProduct().getSku()));
        return skus;
    }
}
