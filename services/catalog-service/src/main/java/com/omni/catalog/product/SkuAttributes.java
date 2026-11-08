package com.omni.catalog.product;

import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/** Chuyển cột skus.attributes (JSONB) ↔ Map. */
@Component
public class SkuAttributes {

    private static final TypeReference<LinkedHashMap<String, Object>> MAP = new TypeReference<>() {
    };

    private final ObjectMapper objectMapper;

    public SkuAttributes(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public Map<String, Object> read(String json) {
        return json == null || json.isBlank() ? Map.of() : objectMapper.readValue(json, MAP);
    }

    /** Sắp xếp key để cùng thuộc tính luôn ra cùng chuỗi JSON. */
    public String write(Map<String, String> attributes) {
        return objectMapper.writeValueAsString(attributes == null ? Map.of() : new TreeMap<>(attributes));
    }
}
