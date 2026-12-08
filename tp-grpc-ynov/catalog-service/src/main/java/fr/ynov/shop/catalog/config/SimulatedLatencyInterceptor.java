package fr.ynov.shop.catalog.config;

import io.grpc.Metadata;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;

/**
 * Ralentit artificiellement chaque appel (propriete catalog.simulated-latency).
 * Permet de verifier que order-service n'attend jamais plus que sa deadline.
 */
public class SimulatedLatencyInterceptor implements ServerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(SimulatedLatencyInterceptor.class);

    private final Duration latency;

    public SimulatedLatencyInterceptor(Duration latency) {
        this.latency = latency;
        if (isEnabled()) {
            log.warn("Latence artificielle activee : {} ms par appel", latency.toMillis());
        }
    }

    @Override
    public <ReqT, RespT> ServerCall.Listener<ReqT> interceptCall(ServerCall<ReqT, RespT> call, Metadata headers,
                                                                 ServerCallHandler<ReqT, RespT> next) {
        if (isEnabled() && !isReflectionCall(call)) {
            try {
                Thread.sleep(latency);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        return next.startCall(call, headers);
    }

    private boolean isEnabled() {
        return latency != null && !latency.isZero() && !latency.isNegative();
    }

    /** On ne ralentit pas grpcurl quand il decouvre les services. */
    private static boolean isReflectionCall(ServerCall<?, ?> call) {
        return call.getMethodDescriptor().getFullMethodName().startsWith("grpc.reflection.");
    }
}
