package com.egg.conceptsexplorer.ai;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Generates strict OpenAI-compatible JSON Schemas directly from Java record definitions,
 * making {@link AiDtos} the single source of truth for both request schemas and response deserialization.
 */
public final class JsonSchemas {

    private JsonSchemas() {}

    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.RECORD_COMPONENT)
    public @interface NullableField {}

    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.RECORD_COMPONENT)
    public @interface AllowedValues {
        String[] value();
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> fromRecord(Class<?> recordClass) {
        if (recordClass == null || !recordClass.isRecord()) {
            throw new IllegalArgumentException("Expected a Java record class, got: " + recordClass);
        }
        List<String> required = new ArrayList<>();
        Map<String, Object> properties = new LinkedHashMap<>();

        for (RecordComponent rc : recordClass.getRecordComponents()) {
            required.add(rc.getName());
            boolean nullable = rc.isAnnotationPresent(NullableField.class);
            AllowedValues allowed = rc.getAnnotation(AllowedValues.class);
            properties.put(rc.getName(), schemaForType(rc.getGenericType(), nullable, allowed));
        }

        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("additionalProperties", false);
        schema.put("required", required);
        schema.put("properties", properties);
        return schema;
    }

    private static Map<String, Object> schemaForType(Type type, boolean nullable, AllowedValues allowed) {
        if (type instanceof Class<?> cls) {
            if (cls.isRecord()) {
                return fromRecord(cls);
            }
            if (cls == boolean.class || cls == Boolean.class) {
                return primitiveSchema("boolean", nullable, null);
            }
            if (cls == int.class || cls == Integer.class || cls == long.class || cls == Long.class) {
                return primitiveSchema("integer", nullable, null);
            }
            if (cls == double.class || cls == Double.class || cls == float.class || cls == Float.class) {
                return primitiveSchema("number", nullable, null);
            }
            if (cls == String.class) {
                return primitiveSchema("string", nullable, allowed);
            }
        }
        if (type instanceof ParameterizedType pt && pt.getRawType() instanceof Class<?> raw && List.class.isAssignableFrom(raw)) {
            Type itemType = pt.getActualTypeArguments()[0];
            Map<String, Object> arr = new LinkedHashMap<>();
            arr.put("type", nullable ? List.of("array", "null") : "array");
            arr.put("items", schemaForType(itemType, false, null));
            return arr;
        }
        throw new IllegalArgumentException("Unsupported record field type for JSON schema: " + type);
    }

    private static Map<String, Object> primitiveSchema(String baseType, boolean nullable, AllowedValues allowed) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", nullable ? List.of(baseType, "null") : baseType);
        if (allowed != null && allowed.value().length > 0) {
            m.put("enum", List.of(allowed.value()));
        }
        return m;
    }
}
