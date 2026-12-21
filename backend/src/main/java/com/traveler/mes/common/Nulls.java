package com.traveler.mes.common;

import java.util.function.Supplier;
import org.springframework.data.repository.CrudRepository;
import org.springframework.lang.NonNull;
import org.springframework.lang.Nullable;

/**
 * Null checks that the compiler's null analysis understands (the results are {@code @NonNull}).
 * Use them where a value comes from code without nullness annotations (JDK, records, config, entity
 * getters) and is passed on to an API that requires non-null.
 */
public final class Nulls {
    private Nulls() {}

    /**
     * Returns {@code value}, or fails if it is null. For values that cannot be null by contract
     * (bound configuration, JSON serialization of a non-null object, validated request fields).
     */
    @NonNull
    public static <T> T require(@Nullable T value, String what) {
        if (value == null) {
            throw new IllegalStateException(what + " must not be null");
        }
        return value;
    }

    /**
     * Loads an entity by id. A null id is treated like an unknown one, so it becomes the caller's
     * not-found error rather than a 500 from Spring Data.
     */
    @NonNull
    public static <T, I> T find(CrudRepository<T, I> repo, @Nullable I id, Supplier<ApiException> notFound) {
        if (id == null) {
            throw notFound.get();
        }
        T found = repo.findById(id).orElse(null);
        if (found == null) {
            throw notFound.get();
        }
        return found;
    }
}
