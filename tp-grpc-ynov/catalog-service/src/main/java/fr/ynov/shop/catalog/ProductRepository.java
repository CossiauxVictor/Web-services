package fr.ynov.shop.catalog;

import fr.ynov.shop.catalog.v1.Category;
import fr.ynov.shop.catalog.v1.Product;
import fr.ynov.shop.common.v1.Money;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** Produits en memoire. Le catalogue est en lecture seule, une map non modifiable suffit. */
@Repository
public class ProductRepository {

    private final Map<String, Product> products;

    public ProductRepository() {
        Map<String, Product> data = new LinkedHashMap<>();
        add(data, "BOOK-001", "Clean Architecture",
                "Robert C. Martin - concevoir des logiciels maintenables", Category.CATEGORY_BOOK, 3290);
        add(data, "BOOK-002", "Designing Data-Intensive Applications",
                "Martin Kleppmann - systemes distribues et donnees", Category.CATEGORY_BOOK, 4590);
        add(data, "ELEC-001", "Clavier mécanique",
                "Clavier mecanique AZERTY, switchs tactiles", Category.CATEGORY_ELECTRONICS, 8990);
        add(data, "ELEC-002", "Souris sans fil",
                "Souris sans fil 2.4 GHz", Category.CATEGORY_ELECTRONICS, 2990);
        add(data, "CLOT-001", "Sweat gRPC",
                "Sweat a capuche avec le logo gRPC", Category.CATEGORY_CLOTHING, 3900);
        this.products = Collections.unmodifiableMap(data);
    }

    private static void add(Map<String, Product> data, String sku, String name, String description,
                            Category category, long priceInCents) {
        data.put(sku, Product.newBuilder()
                .setSku(sku)
                .setName(name)
                .setDescription(description)
                .setCategory(category)
                .setPrice(Money.newBuilder().setCurrencyCode("EUR").setAmountMinor(priceInCents))
                .build());
    }

    public Optional<Product> findBySku(String sku) {
        return Optional.ofNullable(products.get(sku));
    }

    public Collection<Product> findAll() {
        return products.values();
    }
}
