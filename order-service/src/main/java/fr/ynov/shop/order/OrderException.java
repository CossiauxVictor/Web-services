package fr.ynov.shop.order;

import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;

/**
 * Echec d'une commande : un code gRPC et le service a l'origine de l'erreur.
 * Quand l'erreur vient d'un autre service, le code d'origine est conserve tel quel.
 */
public class OrderException extends RuntimeException {

    /** Metadonnee (trailer) qui indique le service en cause. */
    public static final Metadata.Key<String> ERROR_SOURCE_KEY =
            Metadata.Key.of("x-error-source", Metadata.ASCII_STRING_MARSHALLER);

    public static final String ORDER_SERVICE = "order-service";
    public static final String CATALOG_SERVICE = "catalog-service";
    public static final String INVENTORY_SERVICE = "inventory-service";

    private final Status.Code code;
    private final String source;

    public OrderException(Status.Code code, String source, String message) {
        super(message);
        this.code = code;
        this.source = source;
    }

    public static OrderException invalid(String message) {
        return new OrderException(Status.Code.INVALID_ARGUMENT, ORDER_SERVICE, message);
    }

    /** Erreur recue d'un autre service : on garde son code et on note sa provenance. */
    public static OrderException fromRemote(String source, StatusRuntimeException e) {
        Status status = e.getStatus();
        String detail = status.getDescription() != null ? status.getDescription() : "erreur sans description";
        if (status.getCode() == Status.Code.DEADLINE_EXCEEDED) {
            // la description technique de grpc-java (etat des connexions...) n'apporte rien au client
            detail = "pas de reponse dans le delai imparti";
        } else if (status.getCode() == Status.Code.UNAVAILABLE) {
            detail = "service injoignable (" + detail + ")";
        }
        return new OrderException(status.getCode(), source, detail);
    }

    public Status.Code code() {
        return code;
    }

    public String source() {
        return source;
    }

    /** Description envoyee au client : le service en cause est indique entre crochets. */
    public String description() {
        return "[" + source + "] " + getMessage();
    }

    public StatusRuntimeException toStatusException() {
        Metadata trailers = new Metadata();
        trailers.put(ERROR_SOURCE_KEY, source);
        return Status.fromCode(code).withDescription(description()).asRuntimeException(trailers);
    }
}
