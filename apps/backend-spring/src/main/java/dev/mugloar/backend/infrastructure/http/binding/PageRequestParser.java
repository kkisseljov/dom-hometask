package dev.mugloar.backend.infrastructure.http.binding;

import org.springframework.data.domain.PageRequest;
import org.springframework.util.MultiValueMap;

import java.util.List;
import java.util.Optional;

/** Parses zero-based page and size parameters for endpoints with a fixed server order. */
public final class PageRequestParser {

    private PageRequestParser() {}

    public static Optional<PageRequest> parseFixedOrder(
            MultiValueMap<String, String> parameters, int defaultSize, int maxSize
    ) {
        if (parameters.containsKey("sort")) {
            return Optional.empty();
        }
        try {
            int page = readIntParameter(parameters.get("page"), 0);
            int size = readIntParameter(parameters.get("size"), defaultSize);
            if (page < 0 || size < 1 || size > maxSize) {
                return Optional.empty();
            }

            // JPA's first-result offset is an int.
            long offset = (long) page * size;
            if (offset > Integer.MAX_VALUE) {
                return Optional.empty();
            }

            return Optional.of(PageRequest.of(page, size));
        } catch (IllegalArgumentException failure) {
            return Optional.empty();
        }
    }

    private static int readIntParameter(List<String> values, int defaultValue) {
        if (values == null) {
            return defaultValue;
        }
        if (values.size() != 1) {
            throw new IllegalArgumentException("Repeated pagination parameter");
        }
        return Integer.parseInt(values.getFirst());
    }
}
