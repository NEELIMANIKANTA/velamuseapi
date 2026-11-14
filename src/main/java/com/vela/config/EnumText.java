package com.vela.config;

import jakarta.persistence.AttributeConverter;

/**
 * Stores an enum as its name in a plain text column. Unlike @Enumerated, the database gets no ENUM type or CHECK
 * constraint listing the values, so adding a value later never needs a schema change (schema updates don't widen them).
 * Use with a small public subclass per enum: {@code public static class C extends EnumText<Kind> { public C() { super(Kind.class); } }}.
 */
public abstract class EnumText<E extends Enum<E>> implements AttributeConverter<E, String> {

    private final Class<E> type;

    protected EnumText(Class<E> type) {
        this.type = type;
    }

    @Override
    public String convertToDatabaseColumn(E value) {
        return value == null ? null : value.name();
    }

    @Override
    public E convertToEntityAttribute(String value) {
        return value == null || value.isBlank() ? null : Enum.valueOf(type, value.trim());
    }
}
