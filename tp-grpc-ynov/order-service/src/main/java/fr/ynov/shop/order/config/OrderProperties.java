package fr.ynov.shop.order.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * @param downstreamTimeout temps maximal d'attente d'un appel vers un autre service (deadline gRPC)
 */
@ConfigurationProperties("order")
public record OrderProperties(@DefaultValue("2s") Duration downstreamTimeout) {

    public OrderProperties {
        if (downstreamTimeout.isZero() || downstreamTimeout.isNegative()) {
            throw new IllegalArgumentException("order.downstream-timeout doit etre strictement positif");
        }
    }
}
