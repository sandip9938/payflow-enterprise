package com.payflow.common.web;

import java.util.List;
import java.util.Objects;
import org.springframework.data.domain.Page;

/**
 * Stable paginated response envelope decoupled from Spring Data's {@link Page} serialization format.
 *
 * @param <T> item type
 */
public record PagedResponse<T>(
        List<T> content,
        int page,
        int size,
        long totalElements,
        int totalPages,
        boolean first,
        boolean last,
        boolean hasNext,
        boolean hasPrevious
) {

    public PagedResponse {
        content = List.copyOf(Objects.requireNonNull(content, "content must not be null"));
    }

    public static <T> PagedResponse<T> from(Page<T> page) {
        Objects.requireNonNull(page, "page must not be null");
        return new PagedResponse<>(
                page.getContent(),
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages(),
                page.isFirst(),
                page.isLast(),
                page.hasNext(),
                page.hasPrevious()
        );
    }
}
