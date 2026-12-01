package io.github.yergaliuly.quorumlab.node;

import com.sun.net.httpserver.*;
import io.github.yergaliuly.quorumlab.client.*;
import io.github.yergaliuly.quorumlab.kv.KvCommand;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.*;

/** Bounded local API. Status/metrics are diagnostics; GET /kv still goes through the Raft log. */
public final class HttpApi implements AutoCloseable {
    private final HttpServer server;
    private final ExecutorService workers=new ThreadPoolExecutor(8,8,0,TimeUnit.MILLISECONDS,new ArrayBlockingQueue<>(128),
            Thread.ofPlatform().daemon().name("http-api-",0).factory(),new ThreadPoolExecutor.AbortPolicy());
    private final Function<KvCommand,CompletableFuture<ClientReply>> submit;
    private final Supplier<Map<String,Object>> status;
    private final long timeoutMillis;
    private final AtomicLong requests=new AtomicLong(),nanos=new AtomicLong();
    private final AtomicBoolean closed=new AtomicBoolean();
    public HttpApi(NodeConfig config,Function<KvCommand,CompletableFuture<ClientReply>> submit,Supplier<Map<String,Object>> status) throws IOException {
        this.submit=submit;this.status=status;timeoutMillis=config.requestTimeoutMillis();
        server=HttpServer.create(config.httpBind(),128);server.setExecutor(workers);server.createContext("/",this::handle);
    }
    public void start() { server.start(); }
    private void handle(HttpExchange exchange) throws IOException {
        long start=System.nanoTime();requests.incrementAndGet();
        try {
            String path=exchange.getRequestURI().getRawPath(),method=exchange.getRequestMethod();
            if(exchange.getRequestURI().getRawQuery()!=null)throw new IllegalArgumentException("Query parameters are not supported");
            if(path.equals("/v1/status") && method.equals("GET")) {
                var data=new LinkedHashMap<>(status.get());data.put("httpRequests",requests.get());data.put("httpNanos",nanos.get());
                respond(exchange,200,HttpKvCodec.json(data),"application/json");return;
            }
            if(path.equals("/metrics") && method.equals("GET")) { respond(exchange,200,metrics(),"text/plain; version=0.0.4; charset=utf-8");return; }
            if(!path.startsWith("/v1/kv/")){respond(exchange,404,HttpKvCodec.json(Map.of("code","NOT_FOUND")),"application/json");return;}
            var lengths=exchange.getRequestHeaders().get("Content-Length");
            if(lengths!=null && (lengths.size()!=1 || Long.parseLong(lengths.getFirst())<0 || Long.parseLong(lengths.getFirst())>HttpKvCodec.MAX_BODY_BYTES))throw new IllegalArgumentException("Invalid body length");
            if(method.equals("PUT") || method.equals("POST")) {
                var types=exchange.getRequestHeaders().get("Content-Type");
                if(types==null || types.size()!=1 || !types.getFirst().toLowerCase(Locale.ROOT).matches("application/json(?:;\\s*charset=utf-8)?"))throw new IllegalArgumentException("Content-Type application/json required");
            }
            byte[] body=exchange.getRequestBody().readNBytes(HttpKvCodec.MAX_BODY_BYTES+1);
            var command=HttpKvCodec.command(method,path,exchange.getRequestHeaders(),body);
            ClientReply reply;
            try { reply=submit.apply(command).get(timeoutMillis+250,TimeUnit.MILLISECONDS); }
            catch(TimeoutException | ExecutionException e) { reply=new ClientReply.Retry(ClientReply.Reason.OUTCOME_UNKNOWN,Optional.empty()); }
            catch(InterruptedException e) { Thread.currentThread().interrupt();reply=new ClientReply.Retry(ClientReply.Reason.OUTCOME_UNKNOWN,Optional.empty()); }
            var response=HttpKvCodec.response(reply);respond(exchange,response.status(),response.body(),"application/json");
        } catch(IllegalArgumentException invalid) {
            respond(exchange,400,HttpKvCodec.json(Map.of("code","INVALID_ARGUMENT","message",Objects.toString(invalid.getMessage(),"Invalid request"))),"application/json");
        } finally { nanos.addAndGet(System.nanoTime()-start);exchange.close(); }
    }
    private byte[] metrics() {
        var output=new StringBuilder();status.get().forEach((key,value)->{
            if(value instanceof Number number)output.append("quorumlab_").append(key.replaceAll("([a-z])([A-Z])","$1_$2").toLowerCase(Locale.ROOT)).append(' ').append(number).append('\n');
        });
        output.append("quorumlab_http_requests_total ").append(requests.get()).append('\n').append("quorumlab_http_duration_nanoseconds_total ").append(nanos.get()).append('\n');
        return output.toString().getBytes(StandardCharsets.UTF_8);
    }
    private static void respond(HttpExchange exchange,int status,byte[] body,String contentType) throws IOException {
        exchange.getResponseHeaders().set("Content-Type",contentType);exchange.getResponseHeaders().set("Cache-Control","no-store");
        exchange.sendResponseHeaders(status,body.length);exchange.getResponseBody().write(body);
    }
    @Override public void close() { if(closed.compareAndSet(false,true)){server.stop(0);workers.shutdownNow();} }
}
