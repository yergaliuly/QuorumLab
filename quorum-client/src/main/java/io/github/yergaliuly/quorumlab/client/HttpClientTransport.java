package io.github.yergaliuly.quorumlab.client;

import io.github.yergaliuly.quorumlab.kv.*;
import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.nio.ByteBuffer;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.concurrent.*;

/** Deadline-bounded HTTP attempts. KvClient retains identity and payload across unknown outcomes. */
public final class HttpClientTransport implements ClientTransport,AutoCloseable {
    private final HttpClient client;
    private final Duration deadline;
    public HttpClientTransport(Duration deadline) {
        if(deadline.isNegative() || deadline.isZero() || deadline.compareTo(Duration.ofMinutes(2))>0)throw new IllegalArgumentException("Invalid deadline");
        this.deadline=deadline;client=HttpClient.newBuilder().connectTimeout(deadline).followRedirects(HttpClient.Redirect.NEVER).version(HttpClient.Version.HTTP_1_1).build();
    }
    @Override public ClientReply send(String endpoint,Bytes canonicalCommand) throws IOException {
        var base=URI.create(endpoint);
        if(!"http".equals(base.getScheme()) || base.getHost()==null || !base.getPath().isEmpty() || base.getRawQuery()!=null || base.getRawFragment()!=null || base.getUserInfo()!=null)throw new IllegalArgumentException("Expected HTTP base endpoint");
        var command=CommandCodec.decode(canonicalCommand.toArray());var wire=HttpKvCodec.request(command);
        var request=HttpRequest.newBuilder(URI.create(endpoint+wire.path())).timeout(deadline).method(wire.method(),HttpRequest.BodyPublishers.ofByteArray(wire.body()));
        wire.headers().forEach(request::header);
        var attempt=client.sendAsync(request.build(),ignored->new BoundedBody());
        try {
            var response=attempt.get(deadline.toNanos(),TimeUnit.NANOSECONDS);
                var reply=HttpKvCodec.reply(response.statusCode(),response.body());
                if(reply instanceof ClientReply.Completed done && done.result().code()==KvResult.Code.OK) {
                    boolean read=command.operation()==KvCommand.Operation.GET;
                    if(done.result().value().isPresent()!=read || done.result().revision()==0)throw new IllegalArgumentException("Invalid successful response");
                }
                return reply;
        } catch(InterruptedException e) { attempt.cancel(true);Thread.currentThread().interrupt();throw new IOException("HTTP attempt interrupted; outcome unknown",e); }
        catch(TimeoutException e) { attempt.cancel(true);throw new IOException("HTTP deadline expired; outcome unknown",e); }
        catch(ExecutionException e) { throw new IOException("HTTP attempt failed; outcome unknown",e.getCause()); }
        catch(IllegalArgumentException e) { throw new IOException("Invalid API response; outcome unknown",e); }
    }
    private static final class BoundedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final CompletableFuture<byte[]> body=new CompletableFuture<>();
        private final ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        private Flow.Subscription subscription;
        @Override public CompletionStage<byte[]> getBody() { return body; }
        @Override public void onSubscribe(Flow.Subscription s) { if(subscription!=null){s.cancel();return;}subscription=s;s.request(1); }
        @Override public void onNext(List<ByteBuffer> buffers) {
            for(var buffer:buffers) {
                if(buffer.remaining()>HttpKvCodec.MAX_BODY_BYTES-bytes.size()) { subscription.cancel();body.completeExceptionally(new IOException("API response too large"));return; }
                byte[] chunk=new byte[buffer.remaining()];buffer.get(chunk);bytes.writeBytes(chunk);
            }
            subscription.request(1);
        }
        @Override public void onError(Throwable failure) { body.completeExceptionally(failure); }
        @Override public void onComplete() { body.complete(bytes.toByteArray()); }
    }
    @Override public void close() { client.shutdownNow(); }
}
