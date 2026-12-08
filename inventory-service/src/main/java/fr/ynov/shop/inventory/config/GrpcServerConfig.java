package fr.ynov.shop.inventory.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.grpc.server.GlobalServerInterceptor;

@Configuration(proxyBeanMethods = false)
public class GrpcServerConfig {

    @Bean
    @GlobalServerInterceptor
    CallLoggingInterceptor callLoggingInterceptor() {
        return new CallLoggingInterceptor();
    }
}
