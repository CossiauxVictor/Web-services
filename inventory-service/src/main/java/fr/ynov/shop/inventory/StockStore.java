package fr.ynov.shop.inventory;

import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Stock en memoire.
 * Toutes les operations qui lisent puis modifient le stock sont synchronisees sur le meme verrou :
 * deux reservations simultanees ne peuvent donc pas lire la meme quantite et rendre le stock negatif.
 */
@Component
public class StockStore {

    public record Reservation(String id, String sku, int quantity) {
    }

    public record ReservationResult(Reservation reservation, int remaining) {
    }

    public record ReleaseResult(Reservation reservation, int remaining, boolean released) {
    }

    public record RestockLine(String sku, int quantity) {
    }

    private final Map<String, Integer> stock = new HashMap<>();
    private final Map<String, Reservation> activeReservations = new HashMap<>();
    private final Map<String, Reservation> releasedReservations = new HashMap<>();

    public StockStore() {
        stock.put("BOOK-001", 10);
        stock.put("BOOK-002", 3);
        stock.put("ELEC-001", 5);
        stock.put("ELEC-002", 0);
        stock.put("CLOT-001", 20);
    }

    /** Quantite disponible, 0 pour une reference inconnue. */
    public synchronized int available(String sku) {
        return stock.getOrDefault(sku, 0);
    }

    public synchronized ReservationResult reserve(String sku, int quantity) {
        int available = available(sku);
        if (quantity > available) {
            throw new InsufficientStockException(sku, quantity, available);
        }
        int remaining = available - quantity;
        stock.put(sku, remaining);
        Reservation reservation = new Reservation(UUID.randomUUID().toString(), sku, quantity);
        activeReservations.put(reservation.id(), reservation);
        return new ReservationResult(reservation, remaining);
    }

    /** Remet en stock les quantites d'une reservation. Un second appel ne fait rien. */
    public synchronized ReleaseResult release(String reservationId) {
        Reservation reservation = activeReservations.remove(reservationId);
        if (reservation != null) {
            int remaining = available(reservation.sku()) + reservation.quantity();
            stock.put(reservation.sku(), remaining);
            releasedReservations.put(reservationId, reservation);
            return new ReleaseResult(reservation, remaining, true);
        }
        Reservation alreadyReleased = releasedReservations.get(reservationId);
        if (alreadyReleased != null) {
            return new ReleaseResult(alreadyReleased, available(alreadyReleased.sku()), false);
        }
        throw new UnknownReservationException(reservationId);
    }

    /**
     * Applique toutes les lignes d'un coup et renvoie le niveau final de chaque reference
     * (dans l'ordre de premiere apparition).
     */
    public synchronized Map<String, Integer> restock(List<RestockLine> lines) {
        // calcul d'abord, ecriture ensuite : en cas de depassement d'entier rien n'est modifie
        Map<String, Integer> levels = new LinkedHashMap<>();
        for (RestockLine line : lines) {
            int current = levels.containsKey(line.sku()) ? levels.get(line.sku()) : available(line.sku());
            levels.put(line.sku(), Math.addExact(current, line.quantity()));
        }
        stock.putAll(levels);
        return levels;
    }
}
