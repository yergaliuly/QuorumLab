package io.github.yergaliuly.quorumlab.client;

import io.github.yergaliuly.quorumlab.kv.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HttpKvCodecTest {
    final UUID id=UUID.fromString("07b71288-06a7-49db-a021-675f44f122f7");
    @Test void roundTripsCommandsWithSlashPlusUnicodeAndEmptyBinaryValue() {
        for(var command:List.of(KvCommand.get("курс/USD+%"),KvCommand.put(id,1,"k/cas",Bytes.empty()),KvCommand.delete(id,2,"k"),KvCommand.cas(id,3,"k",7,Bytes.copyOf(new byte[]{-1,0,42})))) {
            var request=HttpKvCodec.request(command);var headers=new HashMap<String,List<String>>();request.headers().forEach((k,v)->headers.put(k,List.of(v)));
            assertEquals(command,HttpKvCodec.command(request.method(),request.path(),headers,request.body()));
        }
    }
    @Test void rejectsAmbiguousJsonBadNumbersInvalidBase64AndOversizedValues() {
        for(var body:List.of("{}","{\"valueBase64\":null}","{\"valueBase64\":\"!\"}","{\"valueBase64\":\"\",\"x\":1}",
                "{\"valueBase64\":\"\",\"valueBase64\":\"\"}","{\"valueBase64\":\"\"} {}")) {
            assertThrows(IllegalArgumentException.class,()->HttpKvCodec.command("PUT","/v1/kv/k",headers(),body.getBytes(StandardCharsets.UTF_8)));
        }
        for(var number:List.of("-1","1.5","9223372036854775808","null","\"1\"")) {
            var body=("{\"valueBase64\":\"\",\"expectedRevision\":"+number+"}").getBytes(StandardCharsets.UTF_8);
            assertThrows(IllegalArgumentException.class,()->HttpKvCodec.command("POST","/v1/kv/k/cas",headers(),body));
        }
        var large=("{\"valueBase64\":\""+Base64.getEncoder().encodeToString(new byte[65537])+"\"}").getBytes(StandardCharsets.UTF_8);
        assertThrows(IllegalArgumentException.class,()->HttpKvCodec.command("PUT","/v1/kv/k",headers(),large));
    }
    @Test void rejectsMalformedPathMissingOrDuplicateIdentityAndBodyOnRead() {
        for(var path:List.of("/v1/kv/","/v1/kv/%ff","/v1/kv/%c0%af","/v1/kv/%","/v2/kv/k"))
            assertThrows(IllegalArgumentException.class,()->HttpKvCodec.command("GET",path,Map.of(),new byte[0]));
        assertThrows(IllegalArgumentException.class,()->HttpKvCodec.command("GET","/v1/kv/k",Map.of(),new byte[]{1}));
        assertThrows(IllegalArgumentException.class,()->HttpKvCodec.command("DELETE","/v1/kv/k",Map.of(),new byte[0]));
        var bad=headers();bad.put("X-Request-Seq",List.of("1","2"));
        assertThrows(IllegalArgumentException.class,()->HttpKvCodec.command("DELETE","/v1/kv/k",bad,new byte[0]));
    }
    @Test void roundTripsTerminalAndRetryRepliesAndChecksStatusConsistency() {
        var replies=new ArrayList<ClientReply>();
        for(var code:KvResult.Code.values())replies.add(new ClientReply.Completed(KvResult.of(code,code.consumesSequence()?7:0)));
        replies.add(new ClientReply.Completed(new KvResult(KvResult.Code.OK,Optional.of(Bytes.copyOf(new byte[]{42})),8)));
        for(var reason:ClientReply.Reason.values())replies.add(new ClientReply.Retry(reason,Optional.of("http://127.0.0.1:8101")));
        for(var reply:replies) { var r=HttpKvCodec.response(reply);assertEquals(reply,HttpKvCodec.reply(r.status(),r.body()));assertThrows(IllegalArgumentException.class,()->HttpKvCodec.reply(418,r.body())); }
    }
    Map<String,List<String>> headers() { var h=new HashMap<String,List<String>>();h.put("X-Client-Id",List.of(id.toString()));h.put("X-Request-Seq",List.of("1"));return h; }
}
