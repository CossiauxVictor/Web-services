package fr.ynov.shop.catalog.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.grpc.server.GlobalServerInterceptor;

@Configuration(proxyBeanMethods = false)
public class GrpcServerConfig {

    /** En premier : la duree mesuree inclut la latence simulee. */
    @Bean
    @GlobalServerInterceptor
    @Order(Ordered.HIGHEST_PRECEDENCE)
    CallLoggingInterceptor callLoggingInterceptor() {
        return new CallLoggingInterceptor();
    }

    @Bean
    @GlobalServerInterceptor
    @Order(Ordered.LOWEST_PRECEDENCE)
    SimulatedLatencyInterceptor simulatedLatencyInterceptor(CatalogProperties properties) {
        return new SimulatedLatencyInterceptor(properties.simulatedLatency());
    }
}
