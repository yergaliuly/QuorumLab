package io.github.yergaliuly.quorumlab.checker;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import io.github.yergaliuly.quorumlab.kv.*;
import java.io.IOException;
import java.util.*;

/** Explicit versioned interchange schema shared with an independently implemented Go decoder/model. */
public final class ExternalHistoryCodec {
    public static final int MAX_BYTES=64*1024*1024;
    private static final ObjectMapper JSON=new ObjectMapper(JsonFactory.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .streamReadConstraints(StreamReadConstraints.builder().maxDocumentLength(MAX_BYTES).maxNestingDepth(8).maxStringLength(90_000).maxNumberLength(20).build()).build())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private ExternalHistoryCodec(){}
    public static byte[] encode(ExternalHistory history) {
        var root=JSON.createObjectNode().put("schema",history.schema()).put("maxSessions",history.maxSessions());var operations=root.putArray("operations");
        for(var operation:history.operations()) {
            var item=operations.addObject().put("id",operation.id()).put("call",operation.invokedAt());
            if(operation.completedAt().isPresent())item.put("return",operation.completedAt().getAsLong());else item.putNull("return");
            var command=operation.command();var input=item.putObject("command").put("operation",command.operation().name()).put("key",command.key())
                    .put("valueBase64",base64(command.value())).put("expectedRevision",command.expectedRevision());
            if(command.request().isPresent()) {var request=command.request().get();input.putObject("request").put("clientId",request.clientId().toString()).put("sequence",request.sequence());}
            else input.putNull("request");
            if(operation.result().isPresent()) {
                var result=operation.result().get();var output=item.putObject("result").put("code",result.code().name()).put("revision",result.revision());
                if(result.value().isPresent())output.put("valueBase64",base64(result.value().get()));else output.putNull("valueBase64");
            } else item.putNull("result");
        }
        try {byte[] bytes=JSON.writeValueAsBytes(root);if(bytes.length>MAX_BYTES)throw new IllegalArgumentException("History exceeds size limit");return bytes;}
        catch(IOException invalid){throw new IllegalArgumentException("Cannot encode history",invalid);}
    }
    public static ExternalHistory decode(byte[] bytes) {
        Objects.requireNonNull(bytes);if(bytes.length>MAX_BYTES)throw new IllegalArgumentException("History exceeds size limit");
        try {
            var root=JSON.readTree(bytes);exact(root,Set.of("schema","maxSessions","operations"));var array=root.get("operations");
            if(!array.isArray() || array.size()>ExternalHistory.MAX_OPERATIONS)throw new IllegalArgumentException("Invalid operation list");
            var operations=new ArrayList<HistoryOperation>();
            for(var item:array) {
                exact(item,Set.of("id","call","return","command","result"));
                OptionalLong returned=item.get("return").isNull()?OptionalLong.empty():OptionalLong.of(number(item,"return"));
                var input=item.get("command");exact(input,Set.of("operation","key","valueBase64","expectedRevision","request"));
                Optional<KvCommand.RequestId> request=Optional.empty();var rawRequest=input.get("request");
                if(!rawRequest.isNull()) {
                    exact(rawRequest,Set.of("clientId","sequence"));String raw=text(rawRequest,"clientId");UUID client=UUID.fromString(raw);
                    if(!client.toString().equalsIgnoreCase(raw))throw new IllegalArgumentException("Invalid UUID");request=Optional.of(new KvCommand.RequestId(client,number(rawRequest,"sequence")));
                }
                var command=new KvCommand(KvCommand.Operation.valueOf(text(input,"operation")),text(input,"key"),value(input,"valueBase64"),number(input,"expectedRevision"),request);
                Optional<KvResult> result=Optional.empty();var output=item.get("result");
                if(!output.isNull()) {
                    exact(output,Set.of("code","revision","valueBase64"));result=Optional.of(new KvResult(KvResult.Code.valueOf(text(output,"code")),
                            output.get("valueBase64").isNull()?Optional.empty():Optional.of(value(output,"valueBase64")),number(output,"revision")));
                }
                operations.add(new HistoryOperation(number(item,"id"),number(item,"call"),returned,command,result));
            }
            return new ExternalHistory(Math.toIntExact(number(root,"schema")),Math.toIntExact(number(root,"maxSessions")),operations);
        } catch(IOException | ArithmeticException invalid){throw new IllegalArgumentException("Malformed history",invalid);}
    }
    private static void exact(JsonNode node,Set<String> fields) {
        if(node==null || !node.isObject())throw new IllegalArgumentException("Expected object");var actual=new HashSet<String>();node.fieldNames().forEachRemaining(actual::add);
        if(!actual.equals(fields))throw new IllegalArgumentException("Unexpected or missing fields");
    }
    private static long number(JsonNode node,String name) {
        var value=node.get(name);if(value==null || !value.isIntegralNumber() || !value.canConvertToLong() || value.longValue()<0)throw new IllegalArgumentException("Expected nonnegative int64: "+name);return value.longValue();
    }
    private static String text(JsonNode node,String name){var value=node.get(name);if(value==null || !value.isTextual())throw new IllegalArgumentException("Expected string: "+name);return value.textValue();}
    private static String base64(Bytes value){return Base64.getEncoder().encodeToString(value.toArray());}
    private static Bytes value(JsonNode node,String name) {
        String encoded=text(node,name);byte[] value=Base64.getDecoder().decode(encoded);
        if(value.length>KvCommand.MAX_VALUE_BYTES || !Base64.getEncoder().encodeToString(value).equals(encoded))throw new IllegalArgumentException("Invalid canonical base64 value");return Bytes.copyOf(value);
    }
}
