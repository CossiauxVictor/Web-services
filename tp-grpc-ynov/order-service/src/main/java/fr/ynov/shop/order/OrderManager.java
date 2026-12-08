package fr.ynov.shop.order;

import com.google.protobuf.Timestamp;
import fr.ynov.shop.catalog.v1.CatalogServiceGrpc;
import fr.ynov.shop.catalog.v1.GetProductRequest;
import fr.ynov.shop.catalog.v1.Product;
import fr.ynov.shop.common.v1.Money;
import fr.ynov.shop.inventory.v1.InventoryServiceGrpc;
import fr.ynov.shop.inventory.v1.ReleaseReservationRequest;
import fr.ynov.shop.inventory.v1.ReserveStockRequest;
import fr.ynov.shop.inventory.v1.ReserveStockResponse;
import fr.ynov.shop.order.config.OrderProperties;
import fr.ynov.shop.order.v1.CreateOrderRequest;
import fr.ynov.shop.order.v1.Order;
import fr.ynov.shop.order.v1.OrderItem;
import fr.ynov.shop.order.v1.OrderLine;
import fr.ynov.shop.order.v1.OrderStatus;
import io.grpc.Deadline;
import io.grpc.ManagedChannel;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.AbstractStub;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * Logique de prise de commande : validation, verification des produits, reservation du stock, calcul.
 * Independante du transport gRPC cote serveur (utilisee par l'appel unaire et par le flux de lot).
 */
@Service
public class OrderManager {

    private static final Logger log = LoggerFactory.getLogger(OrderManager.class);

    private final CatalogServiceGrpc.CatalogServiceBlockingStub catalog;
    private final InventoryServiceGrpc.InventoryServiceBlockingStub inventory;
    private final OrderRepository repository;
    private final OrderProperties properties;
    private final Clock clock;

    public OrderManager(CatalogServiceGrpc.CatalogServiceBlockingStub catalog,
                        InventoryServiceGrpc.InventoryServiceBlockingStub inventory,
                        OrderRepository repository,
                        OrderProperties properties) {
        this.catalog = catalog;
        this.inventory = inventory;
        this.repository = repository;
        this.properties = properties;
        this.clock = Clock.systemUTC();
    }

    public Order create(CreateOrderRequest request) {
        validate(request);

        // 1. Tous les produits sont verifies AVANT toute reservation : un produit inconnu ne reserve rien.
        Map<String, Product> products = new LinkedHashMap<>();
        for (OrderItem item : request.getItemsList()) {
            String sku = item.getSku().trim();
            if (!products.containsKey(sku)) {
                products.put(sku, fetchProduct(sku));
            }
        }

        // 2. Calcul des montants (en centimes, pas de nombre a virgule), avant de reserver quoi que ce soit
        String currency = commonCurrency(products.values());
        List<OrderLine.Builder> lines = new ArrayList<>();
        long total = 0;
        try {
            for (OrderItem item : request.getItemsList()) {
                Product product = products.get(item.getSku().trim());
                long unitPrice = product.getPrice().getAmountMinor();
                long lineTotal = Math.multiplyExact(unitPrice, item.getQuantity());
                total = Math.addExact(total, lineTotal);
                lines.add(OrderLine.newBuilder()
                        .setSku(product.getSku())
                        .setProductName(product.getName())
                        .setQuantity(item.getQuantity())
                        .setUnitPrice(money(currency, unitPrice))
                        .setLineTotal(money(currency, lineTotal)));
            }
        } catch (ArithmeticException e) {
            throw OrderException.invalid("Montant de la commande trop eleve");
        }

        // 3. Reservation ligne par ligne ; au premier echec, on annule ce qui a deja ete reserve.
        List<ReserveStockResponse> reservations = reserveAll(request.getItemsList());

        Order.Builder order = Order.newBuilder()
                .setId(UUID.randomUUID().toString())
                .setCustomerId(request.getCustomerId().trim())
                .setStatus(OrderStatus.ORDER_STATUS_CONFIRMED)
                .setCreatedAt(now())
                .setTotal(money(currency, total));
        for (int i = 0; i < lines.size(); i++) {
            order.addLines(lines.get(i).setReservationId(reservations.get(i).getReservationId()));
        }

        Order created = order.build();
        repository.save(created);
        log.info("Commande {} creee pour {} : {} ligne(s), total {} centimes", created.getId(),
                created.getCustomerId(), created.getLinesCount(), total);
        return created;
    }

    public Order get(String orderId) {
        String id = orderId.trim();
        if (id.isEmpty()) {
            throw OrderException.invalid("L'identifiant de commande est obligatoire");
        }
        return repository.findById(id)
                .orElseThrow(() -> new OrderException(Status.Code.NOT_FOUND, OrderException.ORDER_SERVICE,
                        "Commande inconnue : " + id));
    }

    private static void validate(CreateOrderRequest request) {
        if (request.getCustomerId().isBlank()) {
            throw OrderException.invalid("Le client (customer_id) est obligatoire");
        }
        if (request.getItemsCount() == 0) {
            throw OrderException.invalid("La commande doit contenir au moins une ligne");
        }
        for (int i = 0; i < request.getItemsCount(); i++) {
            OrderItem item = request.getItems(i);
            if (item.getSku().isBlank()) {
                throw OrderException.invalid("Ligne " + (i + 1) + " : la reference (sku) est obligatoire");
            }
            if (item.getQuantity() <= 0) {
                throw OrderException.invalid("Ligne " + (i + 1) + " : la quantite doit etre strictement positive"
                        + " (recu : " + item.getQuantity() + ")");
            }
        }
    }

    private Product fetchProduct(String sku) {
        GetProductRequest request = GetProductRequest.newBuilder().setSku(sku).build();
        // lecture seule : peut etre rejouee sans risque
        return callDownstream(OrderException.CATALOG_SERVICE, catalog, true,
                stub -> stub.getProduct(request).getProduct());
    }

    private List<ReserveStockResponse> reserveAll(List<OrderItem> items) {
        List<ReserveStockResponse> done = new ArrayList<>();
        for (OrderItem item : items) {
            ReserveStockRequest request = ReserveStockRequest.newBuilder()
                    .setSku(item.getSku().trim())
                    .setQuantity(item.getQuantity())
                    .build();
            try {
                // pas rejouee : si la premiere tentative a ete traitee, on reserverait deux fois
                done.add(callDownstream(OrderException.INVENTORY_SERVICE, inventory, false,
                        stub -> stub.reserveStock(request)));
            } catch (OrderException e) {
                releaseAll(done);
                throw e;
            }
        }
        return done;
    }

    /** Compensation : remet en stock les lignes deja reservees. */
    private void releaseAll(List<ReserveStockResponse> reservations) {
        for (ReserveStockResponse reservation : reservations) {
            ReleaseReservationRequest request = ReleaseReservationRequest.newBuilder()
                    .setReservationId(reservation.getReservationId())
                    .build();
            try {
                // annulation idempotente cote inventory : peut etre rejouee
                callDownstream(OrderException.INVENTORY_SERVICE, inventory, true,
                        stub -> stub.releaseReservation(request));
                log.info("Reservation {} annulee ({} x {})", reservation.getReservationId(),
                        reservation.getReservedQuantity(), reservation.getSku());
            } catch (OrderException e) {
                // On ne masque pas l'erreur d'origine ; la reservation reste a regulariser.
                log.error("Impossible d'annuler la reservation {} ({} x {}) : {}", reservation.getReservationId(),
                        reservation.getReservedQuantity(), reservation.getSku(), e.description());
            }
        }
    }

    /**
     * Appel vers un autre service avec une deadline de order.downstream-timeout.
     * <p>
     * Si le service vient de redemarrer, le canal peut encore etre en attente de reconnexion (backoff) et
     * echouer tout de suite en UNAVAILABLE. Dans ce cas on force la reconnexion et, si l'appel est
     * idempotent, on le retente une fois. La seconde tentative utilise la MEME deadline : l'attente totale
     * ne depasse jamais le delai configure. Un service vraiment arrete donne toujours UNAVAILABLE.
     */
    private <S extends AbstractStub<S>, T> T callDownstream(String source, S stub, boolean idempotent,
                                                            Function<S, T> rpc) {
        Deadline deadline = Deadline.after(timeoutMillis(), TimeUnit.MILLISECONDS);
        try {
            return rpc.apply(stub.withDeadline(deadline));
        } catch (StatusRuntimeException e) {
            if (e.getStatus().getCode() != Status.Code.UNAVAILABLE) {
                throw OrderException.fromRemote(source, e);
            }
            if (stub.getChannel() instanceof ManagedChannel channel) {
                channel.resetConnectBackoff();
            }
            if (!idempotent || deadline.isExpired()) {
                throw OrderException.fromRemote(source, e);
            }
            log.info("{} indisponible, nouvelle tentative apres reconnexion", source);
            try {
                return rpc.apply(stub.withDeadline(deadline));
            } catch (StatusRuntimeException retry) {
                throw OrderException.fromRemote(source, retry);
            }
        }
    }

    private static String commonCurrency(Iterable<Product> products) {
        String currency = null;
        for (Product product : products) {
            String productCurrency = product.getPrice().getCurrencyCode();
            if (currency == null) {
                currency = productCurrency;
            } else if (!currency.equals(productCurrency)) {
                throw new OrderException(Status.Code.FAILED_PRECONDITION, OrderException.ORDER_SERVICE,
                        "Les produits d'une commande doivent avoir la meme devise");
            }
        }
        return currency;
    }

    private long timeoutMillis() {
        return properties.downstreamTimeout().toMillis();
    }

    private Timestamp now() {
        Instant instant = clock.instant();
        return Timestamp.newBuilder().setSeconds(instant.getEpochSecond()).setNanos(instant.getNano()).build();
    }

    private static Money money(String currency, long amountMinor) {
        return Money.newBuilder().setCurrencyCode(currency).setAmountMinor(amountMinor).build();
    }
}
