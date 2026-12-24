package com.utp.audit;

import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/** Part of a long list. Pass {@code next} back as {@code cursor} to get the following part. */
public record Page<T>(List<T> items, UUID next) {

    public static final int SIZE = 50;

    /** @param rows up to {@link #SIZE} + 1 rows; the extra one shows that there is more */
    public static <T> Page<T> of(List<T> rows, Function<T, UUID> id) {
        return rows.size() <= SIZE ? new Page<>(rows, null)
                : new Page<>(rows.subList(0, SIZE), id.apply(rows.get(SIZE - 1)));
    }
}
