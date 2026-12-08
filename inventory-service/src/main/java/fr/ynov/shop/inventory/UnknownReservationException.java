package fr.ynov.shop.inventory;

public class UnknownReservationException extends RuntimeException {

    public UnknownReservationException(String reservationId) {
        super("Reservation inconnue : " + reservationId);
    }
}
