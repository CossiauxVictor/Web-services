package fr.ynov.shop.catalog.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * @param simulatedLatency latence ajoutee a chaque appel recu (0 par defaut)
 */
@ConfigurationProperties("catalog")
public record CatalogProperties(@DefaultValue("0s") Duration simulatedLatency) {
}
