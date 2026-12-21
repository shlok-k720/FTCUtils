package com.rmsftc.utils.config.vars;

import java.util.Map;

/**
 * The built-in value encodings behind {@link VarSnapshot}, plus the
 * encode/decode dispatch {@link Variables} uses. Most code never calls
 * this directly; it is public so a custom {@link VarStorage} or a seed
 * builder can encode values the same way the library does.
 *
 * <p>Numeric values coerce across numeric types on decode (a stored
 * {@code int} can load into a {@code Double} var), because dashboard
 * tuning routinely writes whole numbers for double gains. Everything
 * else is strict: a stored string never silently becomes a number.
 */
public final class VarValueCodecs {
    public static final String DOUBLE = "double";
    public static final String FLOAT = "float";
    public static final String INT = "int";
    public static final String LONG = "long";
    public static final String BOOLEAN = "boolean";
    public static final String STRING = "string";
    public static final String ENUM_PREFIX = "enum:";

    private VarValueCodecs() {}

    /** An encoded value with the type tag it was encoded under. */
    public static final class Encoded {
        private final String type;
        private final String value;

        Encoded(String type, String value) {
            this.type = type;
            this.value = value;
        }

        public String getType() {
            return type;
        }

        /** The encoded string, or null when the value was null. */
        public String getValue() {
            return value;
        }
    }

    static boolean isBuiltInTypeId(String typeId) {
        return DOUBLE.equals(typeId) || FLOAT.equals(typeId)
                || INT.equals(typeId) || LONG.equals(typeId)
                || BOOLEAN.equals(typeId) || STRING.equals(typeId)
                || (typeId != null && typeId.startsWith(ENUM_PREFIX));
    }

    static boolean isNumericTypeId(String typeId) {
        return DOUBLE.equals(typeId) || FLOAT.equals(typeId)
                || INT.equals(typeId) || LONG.equals(typeId);
    }

    static boolean isNumericClass(Class<?> type) {
        return type == Double.class || type == Float.class
                || type == Integer.class || type == Long.class
                || type == Short.class || type == Byte.class;
    }

    /**
     * Encodes a value under its own type, or returns null when the
     * value's type has no built-in encoding and no registered codec.
     * A null value encodes to null (there is no type to report).
     */
    public static Encoded encode(Object value,
                                 Map<Class<?>, VarValueCodec<?>> codecsByClass) {
        if (value == null) {
            return null;
        }
        if (value instanceof Double) {
            return new Encoded(DOUBLE, Double.toString((Double) value));
        }
        if (value instanceof Float) {
            return new Encoded(FLOAT, Float.toString((Float) value));
        }
        if (value instanceof Integer) {
            return new Encoded(INT, Integer.toString((Integer) value));
        }
        if (value instanceof Long) {
            return new Encoded(LONG, Long.toString((Long) value));
        }
        if (value instanceof Boolean) {
            return new Encoded(BOOLEAN, Boolean.toString((Boolean) value));
        }
        if (value instanceof String) {
            return new Encoded(STRING, (String) value);
        }
        if (value instanceof Enum) {
            Enum<?> enumValue = (Enum<?>) value;
            return new Encoded(ENUM_PREFIX + enumValue.getDeclaringClass().getName(),
                    enumValue.name());
        }
        VarValueCodec<?> codec = findCodec(value.getClass(), codecsByClass);
        if (codec == null) {
            return null;
        }
        return new Encoded(codec.typeId(), encodeWith(codec, value));
    }

    /**
     * Encodes a value under an existing type tag (used for provenance
     * history, whose old/new values share the var's type). Returns null
     * when the value cannot be written under that tag; a null value
     * encodes to null.
     */
    static String encodeAs(String typeId, Object value,
                           Map<String, VarValueCodec<?>> codecsById) {
        if (value == null) {
            return null;
        }
        if (isNumericTypeId(typeId) && value instanceof Number) {
            Number number = (Number) value;
            if (DOUBLE.equals(typeId)) {
                return Double.toString(number.doubleValue());
            }
            if (FLOAT.equals(typeId)) {
                return Float.toString(number.floatValue());
            }
            if (INT.equals(typeId)) {
                return Integer.toString(number.intValue());
            }
            return Long.toString(number.longValue());
        }
        if (BOOLEAN.equals(typeId) && value instanceof Boolean) {
            return Boolean.toString((Boolean) value);
        }
        if (STRING.equals(typeId) && value instanceof String) {
            return (String) value;
        }
        if (typeId.startsWith(ENUM_PREFIX) && value instanceof Enum) {
            Enum<?> enumValue = (Enum<?>) value;
            return (ENUM_PREFIX + enumValue.getDeclaringClass().getName()).equals(typeId)
                    ? enumValue.name() : null;
        }
        VarValueCodec<?> codec = codecsById.get(typeId);
        if (codec != null && codec.type().isInstance(value)) {
            return encodeWith(codec, value);
        }
        return null;
    }

    /**
     * Decodes an encoded value. {@code targetType} is the receiving
     * var's value class when known (numeric coercion and type checking
     * use it); pass null to decode purely from the type tag.
     *
     * @throws VarStorageException when the value does not decode, or
     *         decodes to a type the target cannot hold
     */
    public static Object decode(String typeId, String encoded, Class<?> targetType,
                                Map<String, VarValueCodec<?>> codecsById) {
        if (encoded == null) {
            return null;
        }
        try {
            Object decoded = decodeUnchecked(typeId, encoded, targetType, codecsById);
            if (targetType != null && decoded != null
                    && !targetType.isInstance(decoded)) {
                throw new VarStorageException("Stored " + typeId + " value '"
                        + encoded + "' is a " + decoded.getClass().getSimpleName()
                        + ", not a " + targetType.getSimpleName());
            }
            return decoded;
        } catch (VarStorageException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new VarStorageException("Cannot decode stored " + typeId
                    + " value '" + encoded + "'", e);
        }
    }

    private static Object decodeUnchecked(String typeId, String encoded,
                                          Class<?> targetType,
                                          Map<String, VarValueCodec<?>> codecsById) {
        if (isNumericTypeId(typeId)) {
            Class<?> numericTarget = targetType != null && isNumericClass(targetType)
                    ? targetType : numericClass(typeId);
            return parseNumber(encoded, numericTarget);
        }
        if (BOOLEAN.equals(typeId)) {
            if ("true".equals(encoded)) {
                return Boolean.TRUE;
            }
            if ("false".equals(encoded)) {
                return Boolean.FALSE;
            }
            throw new VarStorageException(
                    "Stored boolean value '" + encoded + "' is not true/false");
        }
        if (STRING.equals(typeId)) {
            return encoded;
        }
        if (typeId.startsWith(ENUM_PREFIX)) {
            return decodeEnum(typeId.substring(ENUM_PREFIX.length()), encoded);
        }
        VarValueCodec<?> codec = codecsById.get(typeId);
        if (codec == null) {
            throw new VarStorageException("No codec registered for stored type '"
                    + typeId + "'; register one with Variables.registerValueCodec");
        }
        return codec.decode(encoded);
    }

    private static Class<?> numericClass(String typeId) {
        if (DOUBLE.equals(typeId)) {
            return Double.class;
        }
        if (FLOAT.equals(typeId)) {
            return Float.class;
        }
        if (INT.equals(typeId)) {
            return Integer.class;
        }
        return Long.class;
    }

    private static Object parseNumber(String encoded, Class<?> target) {
        if (target == Double.class) {
            return Double.valueOf(encoded);
        }
        if (target == Float.class) {
            return Float.valueOf(encoded);
        }
        if (target == Integer.class) {
            // Accept "3.0" for an int var: dashboards write doubles.
            return isWholeNumber(encoded)
                    ? Integer.valueOf(encoded)
                    : (int) Math.round(Double.parseDouble(encoded));
        }
        if (target == Long.class) {
            // Whole numbers parse exactly; only "3.0"-style input goes
            // through double (and its precision limits).
            return isWholeNumber(encoded)
                    ? Long.valueOf(encoded)
                    : Math.round(Double.parseDouble(encoded));
        }
        if (target == Short.class) {
            return (short) Math.round(Double.parseDouble(encoded));
        }
        return (byte) Math.round(Double.parseDouble(encoded));
    }

    private static boolean isWholeNumber(String encoded) {
        return encoded.indexOf('.') < 0 && encoded.indexOf('e') < 0
                && encoded.indexOf('E') < 0;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Object decodeEnum(String className, String constant) {
        Class<?> enumClass;
        try {
            enumClass = Class.forName(className);
        } catch (ClassNotFoundException e) {
            throw new VarStorageException(
                    "Stored enum class '" + className + "' not found", e);
        }
        if (!enumClass.isEnum()) {
            throw new VarStorageException(
                    "Stored enum class '" + className + "' is not an enum");
        }
        try {
            return Enum.valueOf((Class<Enum>) enumClass, constant);
        } catch (IllegalArgumentException e) {
            throw new VarStorageException("Stored enum value '" + constant
                    + "' is not a " + className + " constant", e);
        }
    }

    private static VarValueCodec<?> findCodec(
            Class<?> valueClass, Map<Class<?>, VarValueCodec<?>> codecsByClass) {
        if (codecsByClass == null) {
            return null;
        }
        VarValueCodec<?> exact = codecsByClass.get(valueClass);
        if (exact != null) {
            return exact;
        }
        for (Map.Entry<Class<?>, VarValueCodec<?>> entry : codecsByClass.entrySet()) {
            if (entry.getKey().isAssignableFrom(valueClass)) {
                return entry.getValue();
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static String encodeWith(VarValueCodec<?> codec, Object value) {
        String encoded = ((VarValueCodec<Object>) codec).encode(value);
        if (encoded == null) {
            throw new VarStorageException("Codec '" + codec.typeId()
                    + "' encoded " + value + " to null");
        }
        return encoded;
    }
}
