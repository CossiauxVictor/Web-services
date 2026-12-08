package fr.ynov.shop.inventory.config;

import io.grpc.ForwardingServerCall;
import io.grpc.ForwardingServerCallListener;
import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.Status;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Trace chaque appel recu : methode, code de retour, duree.
 * Branche comme intercepteur global : le code des methodes metier n'est pas touche.
 */
public class CallLoggingInterceptor implements ServerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(CallLoggingInterceptor.class);

    @Override
    public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(ServerCall<ReqT, RespT> call, Metadata headers,
                                                                 ServerCallHandler<ReqT, RespT> next) {
        long start = System.nanoTime();
        String method = call.getMethodDescriptor().getFullMethodName();
        AtomicBoolean logged = new AtomicBoolean(false);

        ServerCall<ReqT, RespT> loggingCall = new ForwardingServerCall.SimpleForwardingServerCall<>(call) {
            @Override
            public void close(Status status, Metadata trailers) {
                if (logged.compareAndSet(false, true)) {
                    logCall(method, status, start);
                }
                super.close(status, trailers);
            }
        };

        ServerCall.Listener<ReqT> listener = next.startCall(loggingCall, headers);
        return new ForwardingServerCallListener.SimpleForwardingServerCallListener<>(listener) {
            @Override
            public void onCancel() {
                // le client a annule ou sa deadline est depassee : close() n'est pas appele dans ce cas
                if (logged.compareAndSet(false, true)) {
                    logCall(method, Status.CANCELLED, start);
                }
                super.onCancel();
            }
        };
    }

    private static void logCall(String method, Status status, long start) {
        long durationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        if (status.isOk()) {
            log.info("{} -> {} ({} ms)", method, status.getCode(), durationMs);
        } else {
            log.warn("{} -> {} ({} ms) {}", method, status.getCode(), durationMs,
                    status.getDescription() == null ? "" : status.getDescription());
        }
    }
}
