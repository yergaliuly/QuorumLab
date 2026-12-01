package io.github.yergaliuly.quorumlab.lab;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static io.github.yergaliuly.quorumlab.lab.LabJson.JSON;

/** Same-origin local control surface. The browser never receives Docker credentials. */
public final class LabHttpServer implements AutoCloseable {
    private final HttpServer server;
    private final Path dist;
    private final LabController controller;
    private final ExecutorService workers=new ThreadPoolExecutor(4,4,0,TimeUnit.SECONDS,new ArrayBlockingQueue<>(32),
            Thread.ofPlatform().daemon().name("lab-http-",0).factory(),new ThreadPoolExecutor.AbortPolicy());
    public LabHttpServer(int port,Path dist,LabController controller) throws IOException {
        if(port<0 || port>65535)throw new IllegalArgumentException("Invalid port");
        this.dist=dist.toRealPath();this.controller=controller;
        if(!Files.isRegularFile(this.dist.resolve("index.html")))throw new IOException("Build dashboard first: missing index.html");
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",port),32);server.setExecutor(workers);server.createContext("/",this::handle);
    }
    public void start(){server.start();}
    public String origin(){return "http://127.0.0.1:"+server.getAddress().getPort();}
    private void handle(HttpExchange exchange) throws IOException {
        try {
            if(!trusted(exchange)){json(exchange,403,Map.of("error","Only the local same-origin dashboard may use this service"));return;}
            String path=exchange.getRequestURI().getPath(),method=exchange.getRequestMethod();
            if(path.equals("/api/replay") && method.equals("GET")) {
                var query=query(exchange.getRequestURI().getRawQuery());
                if(!query.keySet().equals(Set.of("seed","offset")))throw new IllegalArgumentException("Expected seed and offset");
                int seed=Integer.parseInt(query.get("seed")),offset=Integer.parseInt(query.get("offset"));
                if(seed<0 || seed>9 || offset<0 || offset>1_000_000)throw new IllegalArgumentException("Invalid trace position");
                json(exchange,200,controller.replay(seed,offset));return;
            }
            if(exchange.getRequestURI().getRawQuery()!=null)throw new IllegalArgumentException("Unexpected query");
            if(path.equals("/api/state") && method.equals("GET")){json(exchange,200,controller.state());return;}
            if(path.equals("/api/evidence") && method.equals("GET")){json(exchange,200,controller.evidence());return;}
            if(path.equals("/api/action") && method.equals("POST")) {
                if(!single(exchange,"X-QuorumLab-Control","1")){json(exchange,403,Map.of("error","Control header required"));return;}
                if(!single(exchange,"Content-Type","application/json"))throw new IllegalArgumentException("Content-Type application/json required");
                byte[] bytes=exchange.getRequestBody().readNBytes(4097);
                if(bytes.length>4096){json(exchange,413,Map.of("error","Body too large"));return;}
                JsonNode input=JSON.readTree(bytes);
                if(input==null || !input.isObject() || input.size()!=1 || !input.path("action").isTextual())throw new IllegalArgumentException("Expected action only");
                boolean accepted=controller.submit(LabBackend.Action.valueOf(input.get("action").asText()));
                json(exchange,accepted?202:409,Map.of("accepted",accepted));return;
            }
            if(!method.equals("GET") || path.startsWith("/api/")){json(exchange,404,Map.of("error","Not found"));return;}
            staticFile(exchange,path);
        } catch(IllegalArgumentException|com.fasterxml.jackson.core.JacksonException invalid) {
            json(exchange,400,Map.of("error","Invalid request: "+Objects.toString(invalid.getMessage(),"bad input")));
        } catch(Exception|AssertionError failure) {
            json(exchange,500,Map.of("error",failure.getClass().getSimpleName()+": "+Objects.toString(failure.getMessage(),"Failed")));
        } finally {exchange.close();}
    }
    private boolean trusted(HttpExchange exchange) {
        if(!exchange.getRemoteAddress().getAddress().isLoopbackAddress())return false;
        var hosts=exchange.getRequestHeaders().get("Host");if(hosts==null || hosts.size()!=1)return false;
        String host=hosts.getFirst(),port=":"+server.getAddress().getPort();
        if(!host.equals("127.0.0.1"+port) && !host.equals("localhost"+port))return false;
        var origins=exchange.getRequestHeaders().get("Origin");
        if(origins!=null && (origins.size()!=1 || !origins.getFirst().equals("http://"+host)))return false;
        var fetchSite=exchange.getRequestHeaders().getFirst("Sec-Fetch-Site");
        return fetchSite==null || fetchSite.equals("same-origin") || fetchSite.equals("none");
    }
    private static boolean single(HttpExchange e,String name,String value){var values=e.getRequestHeaders().get(name);return values!=null && values.size()==1 && values.getFirst().equals(value);}
    private static Map<String,String> query(String raw) {
        var values=new HashMap<String,String>();if(raw==null)throw new IllegalArgumentException("Query required");
        for(String pair:raw.split("&",-1)){var parts=pair.split("=",-1);if(parts.length!=2 || values.putIfAbsent(parts[0],parts[1])!=null)throw new IllegalArgumentException("Invalid query");}
        return values;
    }
    private void staticFile(HttpExchange exchange,String path) throws IOException {
        if(path.indexOf('\\')>=0 || path.indexOf('\0')>=0 || Arrays.asList(path.split("/")).contains("..")){json(exchange,404,Map.of("error","Not found"));return;}
        Path candidate=dist.resolve(path.equals("/")?"index.html":path.substring(1)).normalize();
        if(!candidate.startsWith(dist) || !Files.isRegularFile(candidate) || !candidate.toRealPath().startsWith(dist) || Files.size(candidate)>16*1024*1024){json(exchange,404,Map.of("error","Not found"));return;}
        String name=candidate.getFileName().toString();String type=name.endsWith(".html")?"text/html; charset=utf-8":name.endsWith(".js")?"text/javascript; charset=utf-8":name.endsWith(".css")?"text/css; charset=utf-8":name.endsWith(".svg")?"image/svg+xml":"application/octet-stream";
        respond(exchange,200,Files.readAllBytes(candidate),type);
    }
    private static void json(HttpExchange e,int status,Object value) throws IOException {respond(e,status,JSON.writeValueAsBytes(value),"application/json; charset=utf-8");}
    private static void respond(HttpExchange e,int status,byte[] bytes,String type) throws IOException {
        var h=e.getResponseHeaders();h.set("Content-Type",type);h.set("Cache-Control","no-store");h.set("X-Content-Type-Options","nosniff");
        h.set("Content-Security-Policy","default-src 'self'; connect-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; object-src 'none'; base-uri 'none'; frame-ancestors 'none'");
        h.set("Referrer-Policy","no-referrer");e.sendResponseHeaders(status,bytes.length);e.getResponseBody().write(bytes);
    }
    @Override public void close(){server.stop(0);workers.shutdownNow();}
}
