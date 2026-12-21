package com.rmsftc.utils.config.vars;

/**
 * How one value type is written into a {@link VarSnapshot} as a string
 * and read back. Built-in codecs cover {@code Double}, {@code Float},
 * {@code Integer}, {@code Long}, {@code Boolean}, {@code String}, and
 * any enum; register a codec with
 * {@link Variables#registerValueCodec(VarValueCodec)} to persist a
 * custom type. Vars whose type has no codec are skipped when a
 * snapshot is taken (and logged), never half-written.
 *
 * @param <T> the value type
 */
public interface VarValueCodec<T> {

    /**
     * The type tag written into snapshots, for example {@code "pose2d"}.
     * Must be stable across releases — old snapshots are read back by
     * this tag — and must not reuse a built-in tag ({@code double},
     * {@code float}, {@code int}, {@code long}, {@code boolean},
     * {@code string}, or anything starting with {@code enum:}).
     */
    String typeId();

    /** The value class this codec handles. */
    Class<T> type();

    /** Encodes a non-null value. Null values are stored as null. */
    String encode(T value);

    /** Decodes a string {@link #encode(Object)} produced. */
    T decode(String encoded);
}
