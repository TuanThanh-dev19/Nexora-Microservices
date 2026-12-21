package com.nexora.report.dto;

import java.util.Set;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.util.MultiValueMap;

import com.nexora.common.exception.InvalidPaginationException;
import com.nexora.common.exception.UnsupportedFilterException;

public record TicketReportQuery(
        TicketReportFilter filter,
        Pageable pageable) {

    private static final Set<String> ALLOWED_PARAMETERS = Set.of(
            "fromDate", "toDate", "locationId", "priority", "page", "size");

    public static TicketReportQuery from(MultiValueMap<String, String> parameters) {
        parameters.forEach((key, values) -> {
            if (!ALLOWED_PARAMETERS.contains(key)) {
                throw new UnsupportedFilterException("Unsupported query parameter.");
            }
            if (values.size() != 1) {
                if (key.equals("page") || key.equals("size")) {
                    throw new InvalidPaginationException("Pagination parameters must occur once.");
                }
                throw new UnsupportedFilterException("Filter parameters must occur once.");
            }
        });

        TicketReportFilter filter = TicketReportFilter.parse(parameters);
        int page = parsePage(parameters.getFirst("page"));
        int size = parseSize(parameters.getFirst("size"));
        Pageable pageable = PageRequest.of(page, size);

        return new TicketReportQuery(filter, pageable);
    }

    private static int parsePage(String value) {
        if (value == null) return 0;
        try {
            if (!value.matches("[0-9]+")) throw new NumberFormatException();
            return Integer.parseInt(value);
        } catch (NumberFormatException exception) {
            throw new InvalidPaginationException("Page must be a non-negative integer.");
        }
    }

    private static int parseSize(String value) {
        if (value == null) return 20;
        try {
            if (!value.matches("[0-9]+")) throw new NumberFormatException();
            int size = Integer.parseInt(value);
            if (size < 1 || size > 100) {
                throw new InvalidPaginationException("Size must be between 1 and 100.");
            }
            return size;
        } catch (NumberFormatException exception) {
            throw new InvalidPaginationException("Size must be between 1 and 100.");
        }
    }
}
