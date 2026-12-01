package io.github.yergaliuly.quorumlab.client;

import io.github.yergaliuly.quorumlab.kv.Bytes;
import java.io.IOException;

/** Each call must have a bounded transport deadline. Payload is already canonical and immutable. */
@FunctionalInterface
public interface ClientTransport {
    ClientReply send(String endpoint,Bytes command) throws IOException;
}
