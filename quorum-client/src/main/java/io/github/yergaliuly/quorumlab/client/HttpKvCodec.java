package io.github.yergaliuly.quorumlab.client;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import io.github.yergaliuly.quorumlab.kv.*;
import java.io.*;
import java.net.URLEncoder;
import java.nio.*;
import java.nio.charset.*;
import java.util.*;

/** Strict, bounded API v1 wire format shared by server and SDK; no Raft semantics here. */
public final class HttpKvCodec {
    public static final int MAX_BODY_BYTES=100_000;
    private static final ObjectMapper JSON=new ObjectMapper(JsonFactory.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(8).maxStringLength(90_000).maxNumberLength(20).maxDocumentLength(MAX_BODY_BYTES).build()).build())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    public record Request(String method,String path,Map<String,String> headers,byte[] body) {
        public Request { headers=Map.copyOf(headers);body=body.clone(); }
        @Override public byte[] body(){return body.clone();}
    }
    public record Response(int status,byte[] body) {
        public Response { body=body.clone(); }
        @Override public byte[] body(){return body.clone();}
    }
    private HttpKvCodec() {}
    public static Request request(KvCommand command) {
        String path="/v1/kv/"+URLEncoder.encode(command.key(),StandardCharsets.UTF_8).replace("+","%20");
        var headers=new LinkedHashMap<String,String>();
        command.request().ifPresent(id->{headers.put("X-Client-Id",id.clientId().toString());headers.put("X-Request-Seq",Long.toString(id.sequence()));});
        String method=switch(command.operation()){case GET->"GET";case PUT->"PUT";case DELETE->"DELETE";case CAS->"POST";};
        byte[] body=new byte[0];
        if(command.operation()==KvCommand.Operation.PUT || command.operation()==KvCommand.Operation.CAS) {
            var fields=new LinkedHashMap<String,Object>();fields.put("valueBase64",Base64.getEncoder().encodeToString(command.value().toArray()));
            if(command.operation()==KvCommand.Operation.CAS){path+="/cas";fields.put("expectedRevision",command.expectedRevision());}
            body=json(fields);headers.put("Content-Type","application/json");
        }
        return new Request(method,path,headers,body);
    }
    public static KvCommand command(String method,String rawPath,Map<String,List<String>> headers,byte[] body) {
        if(body.length>MAX_BODY_BYTES || !rawPath.startsWith("/v1/kv/"))throw new IllegalArgumentException("Invalid path or body size");
        String keyPath=rawPath.substring(7);
        if(method.equals("POST")) { if(!keyPath.endsWith("/cas"))throw new IllegalArgumentException("Expected CAS path");keyPath=keyPath.substring(0,keyPath.length()-4); }
        String key=decodePath(keyPath);
        if(method.equals("GET")){empty(body);return KvCommand.get(key);}
        String rawId=header(headers,"X-Client-Id");var id=UUID.fromString(rawId);
        if(!id.toString().equalsIgnoreCase(rawId))throw new IllegalArgumentException("Invalid UUID");
        String rawSequence=header(headers,"X-Request-Seq");if(!rawSequence.matches("[1-9][0-9]{0,18}"))throw new IllegalArgumentException("Invalid sequence");long sequence=Long.parseLong(rawSequence);
        if(method.equals("DELETE")){empty(body);return KvCommand.delete(id,sequence,key);}
        var fields=object(body);
        return switch(method) {
            case "PUT" -> { exact(fields,Set.of("valueBase64"));yield KvCommand.put(id,sequence,key,value(fields)); }
            case "POST" -> { exact(fields,Set.of("valueBase64","expectedRevision"));yield KvCommand.cas(id,sequence,key,number(fields,"expectedRevision"),value(fields)); }
            default -> throw new IllegalArgumentException("Unsupported method");
        };
    }
    public static Response response(ClientReply reply) {
        var fields=new LinkedHashMap<String,Object>();int status;
        if(reply instanceof ClientReply.Completed done) {
            var result=done.result();fields.put("code",result.code().name());fields.put("revision",result.revision());
            result.value().ifPresent(value->fields.put("valueBase64",Base64.getEncoder().encodeToString(value.toArray())));status=status(result.code());
        } else {
            var retry=(ClientReply.Retry)reply;fields.put("code",retry.reason().name());retry.leaderHint().ifPresent(hint->fields.put("leaderHint",hint));status=status(retry.reason());
        }
        return new Response(status,json(fields));
    }
    public static ClientReply reply(int status,byte[] body) {
        var fields=object(body);String code=text(fields,"code");
        for(var reason:ClientReply.Reason.values())if(reason.name().equals(code)) {
            if(status!=status(reason))throw new IllegalArgumentException("Inconsistent HTTP status");
            exact(fields,fields.has("leaderHint")?Set.of("code","leaderHint"):Set.of("code"));
            return new ClientReply.Retry(reason,fields.has("leaderHint")?Optional.of(text(fields,"leaderHint")):Optional.empty());
        }
        var resultCode=KvResult.Code.valueOf(code);
        if(status!=status(resultCode))throw new IllegalArgumentException("Inconsistent HTTP status");
        exact(fields,fields.has("valueBase64")?Set.of("code","revision","valueBase64"):Set.of("code","revision"));
        return new ClientReply.Completed(new KvResult(resultCode,fields.has("valueBase64")?Optional.of(value(fields)):Optional.empty(),number(fields,"revision")));
    }
    public static byte[] json(Object value) {
        try { return JSON.writeValueAsBytes(value); } catch(IOException e) { throw new IllegalArgumentException("Cannot encode JSON",e); }
    }
    private static JsonNode object(byte[] body) {
        if(body.length>MAX_BODY_BYTES)throw new IllegalArgumentException("Body too large");
        try { var value=JSON.readTree(body);if(value==null || !value.isObject())throw new IllegalArgumentException("Expected JSON object");return value; }
        catch(IOException e) { throw new IllegalArgumentException("Malformed JSON",e); }
    }
    private static void exact(JsonNode node,Set<String> names) {
        var actual=new HashSet<String>();node.fieldNames().forEachRemaining(actual::add);if(!actual.equals(names))throw new IllegalArgumentException("Unexpected or missing fields");
    }
    private static String text(JsonNode node,String name) { var value=node.get(name);if(value==null || !value.isTextual())throw new IllegalArgumentException("Expected string: "+name);return value.textValue(); }
    private static long number(JsonNode node,String name) {
        var value=node.get(name);if(value==null || !value.isIntegralNumber() || !value.canConvertToLong() || value.longValue()<0)throw new IllegalArgumentException("Expected nonnegative int64: "+name);return value.longValue();
    }
    private static Bytes value(JsonNode node) {
        byte[] bytes=Base64.getDecoder().decode(text(node,"valueBase64"));if(bytes.length>KvCommand.MAX_VALUE_BYTES)throw new IllegalArgumentException("Value too large");return Bytes.copyOf(bytes);
    }
    private static String header(Map<String,List<String>> headers,String name) {
        var values=headers.entrySet().stream().filter(e->e.getKey().equalsIgnoreCase(name)).flatMap(e->e.getValue().stream()).toList();
        if(values.size()!=1)throw new IllegalArgumentException("Exactly one "+name+" required");return values.getFirst();
    }
    private static String decodePath(String raw) {
        var bytes=new ByteArrayOutputStream();
        for(int i=0;i<raw.length();i++) {
            char c=raw.charAt(i);if(c>127)throw new IllegalArgumentException("Percent-encode UTF-8 path");
            if(c=='%') { if(i+2>=raw.length())throw new IllegalArgumentException("Truncated escape");int high=Character.digit(raw.charAt(++i),16),low=Character.digit(raw.charAt(++i),16);if(high<0 || low<0)throw new IllegalArgumentException("Invalid escape");bytes.write(high*16+low); }
            else bytes.write(c);
        }
        try { return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes.toByteArray())).toString(); }
        catch(CharacterCodingException e) { throw new IllegalArgumentException("Invalid UTF-8 path",e); }
    }
    private static void empty(byte[] body) { if(body.length!=0)throw new IllegalArgumentException("Unexpected request body"); }
    private static int status(KvResult.Code code) { return switch(code){case OK->200;case KEY_NOT_FOUND->404;case CAS_MISMATCH->412;case SESSION_LIMIT->503;default->400;}; }
    private static int status(ClientReply.Reason reason) { return switch(reason){case NOT_LEADER->409;case OUTCOME_UNKNOWN->504;case BUSY,NO_QUORUM->503;}; }
}
