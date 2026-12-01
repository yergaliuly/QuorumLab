package io.github.yergaliuly.quorumlab.client;

import com.sun.net.httpserver.HttpServer;
import io.github.yergaliuly.quorumlab.kv.*;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HttpClientTransportTest {
    @Test void deadlineIncludesAStalledResponseBody() throws Exception {
        var release=new CountDownLatch(1);var sentHeaders=new CountDownLatch(1);
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/",exchange->{exchange.sendResponseHeaders(200,100);exchange.getResponseBody().write('{');exchange.getResponseBody().flush();sentHeaders.countDown();try{release.await(4,TimeUnit.SECONDS);}catch(InterruptedException e){Thread.currentThread().interrupt();}exchange.close();});
        server.start();
        try(var transport=new HttpClientTransport(Duration.ofMillis(250))) {
            long start=System.nanoTime();
            assertThrows(IOException.class,()->transport.send("http://127.0.0.1:"+server.getAddress().getPort(),Bytes.copyOf(CommandCodec.encode(KvCommand.get("k")))));
            assertEquals(0,sentHeaders.getCount());assertTrue(System.nanoTime()-start<TimeUnit.SECONDS.toNanos(2),"Headers alone must not disable the deadline");
        } finally { release.countDown();server.stop(0); }
    }
    @Test void responseSizeIsBoundedBeforeParsing() throws Exception {
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/",exchange->{exchange.sendResponseHeaders(200,0);try(var out=exchange.getResponseBody()){out.write(new byte[HttpKvCodec.MAX_BODY_BYTES+1]);}});server.start();
        try(var transport=new HttpClientTransport(Duration.ofSeconds(2))) {
            assertThrows(IOException.class,()->transport.send("http://127.0.0.1:"+server.getAddress().getPort(),Bytes.copyOf(CommandCodec.encode(KvCommand.get("k")))));
        } finally {server.stop(0);}
    }
}
