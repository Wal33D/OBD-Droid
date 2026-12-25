package com.obddroid.services;

import com.obddroid.connection.ObdLink;
import com.obddroid.link.ObdError;
import com.obddroid.link.ObdResult;
import com.obddroid.link.decode.Dtc;
import com.obddroid.link.decode.DtcDecoder;
import com.obddroid.link.elm.EcuMessage;

import java.lang.reflect.Proxy;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A link that answers each request with the results queued for it, the last one again and again.
 * Requests are named by the link method; {@code readDtcs} by the service it sends ("03").
 */
public final class FakeDtcLink {

    /** Payloads as an ECU on CAN sends them: P0301 stored, P0171 pending, P0420 permanent. */
    public static final ObdResult<List<Dtc>> STORED = dtcs(Dtc.Kind.STORED, 0x43, 0x01, 0x03, 0x01);
    public static final ObdResult<List<Dtc>> PENDING = dtcs(Dtc.Kind.PENDING, 0x47, 0x01, 0x01, 0x71);
    public static final ObdResult<List<Dtc>> PERMANENT = dtcs(Dtc.Kind.PERMANENT, 0x4A, 0x01, 0x04, 0x20);
    public static final ObdResult<List<Dtc>> NONE = ObdResult.ok(new ArrayList<>());

    /** Every request in the order it was sent. */
    public final List<String> sent = new ArrayList<>();
    private final Map<String, Deque<ObdResult<?>>> answers = new HashMap<>();

    /** Queues the answers to a request. */
    public FakeDtcLink on(String request, ObdResult<?>... results) {
        Deque<ObdResult<?>> queue = new ArrayDeque<>();
        for (ObdResult<?> r : results) {
            queue.add(r);
        }
        answers.put(request, queue);
        return this;
    }

    /** The answers to 03, 07 and 0A. */
    public FakeDtcLink lists(ObdResult<?> stored, ObdResult<?> pending, ObdResult<?> permanent) {
        return on("03", stored).on("07", pending).on("0A", permanent);
    }

    public static <T> ObdResult<T> error(ObdError error) {
        return ObdResult.failure(error);
    }

    public FaultCodeService service() {
        ObdLink link = link();
        return new FaultCodeService(() -> true, () -> link);
    }

    @SuppressWarnings("unchecked")
    public ObdLink link() {
        return (ObdLink) Proxy.newProxyInstance(ObdLink.class.getClassLoader(),
            new Class<?>[] {ObdLink.class}, (proxy, method, args) -> {
                String request = "readDtcs".equals(method.getName())
                    ? String.format("%02X", ((Dtc.Kind) args[0]).service())
                    : method.getName();
                Deque<ObdResult<?>> queue = answers.get(request);
                if (queue == null) {
                    throw new UnsupportedOperationException(request);
                }
                sent.add(request);
                ObdResult<?> answer = queue.size() > 1 ? queue.poll() : queue.peek();
                ((ObdLink.Callback<Object>) args[args.length - 1]).onResult(answer);
                return null;
            });
    }

    private static ObdResult<List<Dtc>> dtcs(Dtc.Kind kind, int... payload) {
        return ObdResult.ok(DtcDecoder.decode(EcuMessage.of(0x7E8, payload), kind, true).dtcs());
    }
}
