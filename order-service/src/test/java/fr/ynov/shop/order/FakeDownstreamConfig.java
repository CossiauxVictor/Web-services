package fr.ynov.shop.order;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * Les faux services sont des BindableService : ils sont exposes par le serveur in-process de test,
 * le meme que celui de order-service. Avec @AutoConfigureTestGrpcTransport, les canaux "catalog"
 * et "inventory" pointent eux aussi vers ce serveur : aucun autre service a demarrer, aucun port ouvert.
 */
@TestConfiguration(proxyBeanMethods = false)
class FakeDownstreamConfig {

    @Bean
    FakeCatalogService fakeCatalogService() {
        return new FakeCatalogService();
    }

    @Bean
    FakeInventoryService fakeInventoryService() {
        return new FakeInventoryService();
    }
}
