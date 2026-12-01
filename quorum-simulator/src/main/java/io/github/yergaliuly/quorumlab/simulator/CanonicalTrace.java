package io.github.yergaliuly.quorumlab.simulator;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.json.JsonMapper;
import io.github.yergaliuly.quorumlab.kv.Bytes;
import java.lang.reflect.*;
import java.util.*;

/** Explicit DTO normalization: never falls back to lossy or identity-dependent toString(). */
public final class CanonicalTrace {
    private static final ObjectMapper JSON=JsonMapper.builder().enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private CanonicalTrace(){}
    public static String json(Object value){return beanJson(normalize(value));}
    public static String beanJson(Object value){try{return JSON.writeValueAsString(value);}catch(JsonProcessingException e){throw new IllegalArgumentException("Cannot encode JSON",e);}}
    public static JsonNode tree(String json){try{return JSON.readTree(json);}catch(JsonProcessingException e){throw new IllegalArgumentException("Invalid JSON",e);}}
    public static <T> T read(String json,Class<T> type){try{return JSON.readValue(json,type);}catch(JsonProcessingException e){throw new IllegalArgumentException("Invalid "+type.getSimpleName()+" JSON",e);}}
    private static Object normalize(Object value) {
        if(value==null || value instanceof String || value instanceof Boolean || value instanceof Number)return value;
        if(value instanceof Enum<?> e)return e.name();
        if(value instanceof UUID id)return id.toString();
        if(value instanceof Bytes bytes)return normalize(bytes.toArray());
        if(value instanceof byte[] bytes)return Map.of("base64",Base64.getEncoder().encodeToString(bytes));
        if(value instanceof Optional<?> optional)return normalize(optional.orElse(null));
        if(value instanceof OptionalLong optional)return optional.isPresent()?optional.getAsLong():null;
        if(value instanceof Map<?,?> map) {
            var result=new TreeMap<String,Object>();
            for(var entry:map.entrySet()) {
                String key=entry.getKey() instanceof String s?s:json(entry.getKey());
                if(result.containsKey(key))throw new IllegalArgumentException("Ambiguous canonical map key");
                result.put(key,normalize(entry.getValue()));
            }
            return result;
        }
        if(value instanceof Set<?> set)return set.stream().map(CanonicalTrace::normalize).sorted(Comparator.comparing(CanonicalTrace::beanJson)).toList();
        if(value instanceof Collection<?> collection)return collection.stream().map(CanonicalTrace::normalize).toList();
        if(value.getClass().isRecord()) {
            var result=new TreeMap<String,Object>();result.put("_type",value.getClass().getName());
            try {
                for(RecordComponent component:value.getClass().getRecordComponents()) {
                    Method accessor=component.getAccessor();if(!accessor.canAccess(value) && !accessor.trySetAccessible())throw new IllegalArgumentException("Inaccessible trace record");
                    result.put(component.getName(),normalize(accessor.invoke(value)));
                }
            } catch(ReflectiveOperationException e){throw new IllegalArgumentException("Cannot normalize record",e);}
            return result;
        }
        throw new IllegalArgumentException("Unsupported trace payload: "+value.getClass().getName());
    }
}
