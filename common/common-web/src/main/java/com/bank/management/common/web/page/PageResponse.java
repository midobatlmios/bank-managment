package com.bank.management.common.web.page;

import java.util.List;
import java.util.function.Function;
import org.springframework.data.domain.Page;

/**
 * The page shape from DESIGN §12: {@code { content, page, size, totalElements, totalPages }}.
 * We build our own instead of returning Spring's {@code Page}: its JSON has many extra fields
 * and can change between Spring versions, which would silently change our API.
 */
public record PageResponse<T>(
        List<T> content,
        int page,
        int size,
        long totalElements,
        int totalPages) {
    public static <E, T> PageResponse<T> from(Page<E> page, Function<E, T> mapper) {
        return new PageResponse<>(
                page.getContent().stream().map(mapper).toList(),
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages());
    }
}
