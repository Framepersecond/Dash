package dash.mcp;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The JSON Schema subset the MCP tools use, with a strict validator and small builders (platform free).
 *
 * <p>Supported keywords: {@code type} (object, string, integer, number, boolean, array), {@code properties},
 * {@code required}, {@code additionalProperties} (the builders always set {@code false}: an unknown argument is an
 * error, never silently ignored), {@code enum}, {@code minLength}, {@code maxLength}, {@code pattern},
 * {@code minimum}, {@code maximum}, {@code items}, {@code minItems}, {@code maxItems}, {@code default} and
 * {@code description} (the last two are documentation only). Types are exact: the string {@code "5"} is not an
 * integer, {@code true} is not a number, and a fractional number is not an integer.
 */
public final class JsonSchema {

    private static final int MAX_ERRORS = 8;

    private JsonSchema() {
    }

    // ------------------------------------------------------------------ builders

    /** Object schema with strictly named properties; {@code required} lists the mandatory ones. */
    public static Map<String, Object> object(Map<String, Object> properties, String... required) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        if (required.length > 0) {
            schema.put("required", List.of(required));
        }
        schema.put("additionalProperties", Boolean.FALSE);
        return schema;
    }

    /** Insertion-ordered property map from alternating name/schema arguments. */
    public static Map<String, Object> props(Object... namesAndSchemas) {
        return McpJson.obj(namesAndSchemas);
    }

    public static Map<String, Object> string(String description, int minLength, int maxLength) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "string");
        schema.put("description", description);
        schema.put("minLength", (long) minLength);
        schema.put("maxLength", (long) maxLength);
        return schema;
    }

    public static Map<String, Object> pattern(Map<String, Object> stringSchema, String regex) {
        stringSchema.put("pattern", regex);
        return stringSchema;
    }

    public static Map<String, Object> integer(String description, long min, long max, Long defaultValue) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "integer");
        schema.put("description", description);
        schema.put("minimum", min);
        schema.put("maximum", max);
        if (defaultValue != null) {
            schema.put("default", defaultValue);
        }
        return schema;
    }

    public static Map<String, Object> bool(String description, boolean defaultValue) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "boolean");
        schema.put("description", description);
        schema.put("default", defaultValue);
        return schema;
    }

    public static Map<String, Object> choice(String description, String defaultValue, String... values) {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "string");
        schema.put("description", description);
        schema.put("enum", List.of(values));
        if (defaultValue != null) {
            schema.put("default", defaultValue);
        }
        return schema;
    }

    // ------------------------------------------------------------------ validation

    /** The problems found (at most {@value #MAX_ERRORS}); empty when {@code value} satisfies {@code schema}. */
    public static List<String> validate(Map<String, Object> schema, Object value) {
        List<String> errors = new ArrayList<>();
        check(schema, value, "$", errors);
        return errors;
    }

    @SuppressWarnings("unchecked")
    private static void check(Map<String, Object> schema, Object value, String path, List<String> errors) {
        if (errors.size() >= MAX_ERRORS) {
            return;
        }
        Object type = schema.get("type");
        if (type instanceof String t && !typeMatches(t, value)) {
            errors.add(path + ": expected " + t + " but got " + describe(value));
            return;
        }
        Object enumeration = schema.get("enum");
        if (enumeration instanceof List<?> allowed && !allowed.contains(value)) {
            errors.add(path + ": must be one of " + allowed);
            return;
        }
        if (value instanceof String text) {
            Number min = (Number) schema.get("minLength");
            Number max = (Number) schema.get("maxLength");
            int length = text.codePointCount(0, text.length());
            if (min != null && length < min.intValue()) {
                errors.add(path + ": must have at least " + min.intValue() + " character(s)");
            }
            if (max != null && length > max.intValue()) {
                errors.add(path + ": must have at most " + max.intValue() + " characters");
            }
            Object pattern = schema.get("pattern");
            if (pattern instanceof String regex && !Pattern.compile(regex).matcher(text).find()) {
                errors.add(path + ": has an invalid format");
            }
        }
        if (value instanceof Number number && !(value instanceof Boolean)) {
            Number min = (Number) schema.get("minimum");
            Number max = (Number) schema.get("maximum");
            if (min != null && number.doubleValue() < min.doubleValue()) {
                errors.add(path + ": must be at least " + min);
            }
            if (max != null && number.doubleValue() > max.doubleValue()) {
                errors.add(path + ": must be at most " + max);
            }
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> properties = (Map<String, Object>) schema.getOrDefault("properties", Map.of());
            Object required = schema.get("required");
            if (required instanceof List<?> names) {
                for (Object name : names) {
                    if (!map.containsKey(name)) {
                        errors.add(path + ": missing required property \"" + name + "\"");
                    }
                }
            }
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String key = String.valueOf(entry.getKey());
                Object sub = properties.get(key);
                if (sub instanceof Map<?, ?> subSchema) {
                    check((Map<String, Object>) subSchema, entry.getValue(), path + "." + key, errors);
                } else if (Boolean.FALSE.equals(schema.get("additionalProperties"))) {
                    errors.add(path + ": unknown property \"" + (key.length() > 40 ? key.substring(0, 40) : key) + "\"");
                }
            }
        }
        if (value instanceof List<?> list) {
            Number minItems = (Number) schema.get("minItems");
            Number maxItems = (Number) schema.get("maxItems");
            if (minItems != null && list.size() < minItems.intValue()) {
                errors.add(path + ": must have at least " + minItems.intValue() + " item(s)");
            }
            if (maxItems != null && list.size() > maxItems.intValue()) {
                errors.add(path + ": must have at most " + maxItems.intValue() + " items");
            }
            Object items = schema.get("items");
            if (items instanceof Map<?, ?> itemSchema) {
                for (int i = 0; i < list.size(); i++) {
                    check((Map<String, Object>) itemSchema, list.get(i), path + "[" + i + "]", errors);
                }
            }
        }
    }

    private static boolean typeMatches(String type, Object value) {
        return switch (type) {
            case "object" -> value instanceof Map<?, ?>;
            case "array" -> value instanceof List<?>;
            case "string" -> value instanceof String;
            case "boolean" -> value instanceof Boolean;
            case "integer" -> value instanceof Long || value instanceof Integer
                    || (value instanceof Double d && d == Math.rint(d) && Math.abs(d) < 9e15);
            case "number" -> value instanceof Number;
            case "null" -> value == null;
            default -> false;
        };
    }

    private static String describe(Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof Map<?, ?>) {
            return "an object";
        }
        if (value instanceof List<?>) {
            return "an array";
        }
        if (value instanceof String) {
            return "a string";
        }
        if (value instanceof Boolean) {
            return "a boolean";
        }
        return "a number";
    }
}
