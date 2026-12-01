package io.github.yergaliuly.quorumlab.lab;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.databind.*;

final class LabJson {
    static final ObjectMapper JSON=new ObjectMapper(JsonFactory.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(40).maxStringLength(2_000_000).build()).build())
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private LabJson(){}
}
