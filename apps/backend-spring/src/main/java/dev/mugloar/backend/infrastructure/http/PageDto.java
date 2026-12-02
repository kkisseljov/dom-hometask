package dev.mugloar.backend.infrastructure.http;

import org.springframework.data.domain.Page;

import java.util.List;

/**
 * Exposes page items and the agreed pagination fields without serializing Spring Data's
 * internal page and sort metadata.
 */
public record PageDto<T>(
        List<T> items,
        int page,
        int size,
        long totalElements,
        int totalPages
) {
    public static <T> PageDto<T> from(Page<T> result) {
        return new PageDto<>(
                result.getContent(),
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.getTotalPages()
        );
    }
}
