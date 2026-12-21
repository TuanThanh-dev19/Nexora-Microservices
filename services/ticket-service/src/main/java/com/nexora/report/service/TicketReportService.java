package com.nexora.report.service;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.nexora.common.exception.BusinessRuleException;
import com.nexora.common.pagination.PageResponse;
import com.nexora.report.dto.TicketReportFilter;
import com.nexora.report.dto.TicketReportQuery;
import com.nexora.report.dto.TicketReportResponse;
import com.nexora.report.dto.TicketReportSummaryResponse;
import com.nexora.ticket.dto.response.TicketSummaryResponse;
import com.nexora.ticket.entity.Ticket;
import com.nexora.ticket.entity.TicketStatus;
import com.nexora.ticket.service.TicketSummaryResolver;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;

@Service
@Transactional(readOnly = true)
public class TicketReportService {

    public static final ZoneId BANGKOK_ZONE = ZoneId.of("Asia/Bangkok");
    private static final int MAX_EXPORT_LIMIT = 10_000;
    private static final List<TicketStatus> ACTIVE_STATUSES = List.of(
            TicketStatus.SUBMITTED,
            TicketStatus.UNDER_REVIEW,
            TicketStatus.ASSIGNED,
            TicketStatus.IN_PROGRESS,
            TicketStatus.REOPENED
    );

    private final EntityManager em;
    private final Clock clock;
    private final TicketSummaryResolver summaries;
    private final TicketCsvExporter csvExporter;

    public TicketReportService(EntityManager em, Clock clock, TicketSummaryResolver summaries, TicketCsvExporter csvExporter) {
        this.em = em;
        this.clock = clock;
        this.summaries = summaries;
        this.csvExporter = csvExporter;
    }

    public record ExportResult(String filename, byte[] content) {}

    public TicketReportResponse getReport(TicketReportQuery query) {
        OffsetDateTime generatedAt = clock.instant().atZone(BANGKOK_ZONE).toOffsetDateTime();

        CriteriaBuilder cb = em.getCriteriaBuilder();

        // 1. Single aggregate query for summary metrics
        CriteriaQuery<Tuple> summaryQuery = cb.createTupleQuery();
        Root<Ticket> summaryRoot = summaryQuery.from(Ticket.class);

        Predicate filters = buildPredicate(cb, summaryRoot, query.filter());

        var activeCondition = summaryRoot.get("status").in(ACTIVE_STATUSES);
        var overdueCondition = cb.and(
                activeCondition,
                cb.isNotNull(summaryRoot.get("slaDueAt")),
                cb.lessThan(summaryRoot.<OffsetDateTime>get("slaDueAt"), generatedAt)
        );

        List<jakarta.persistence.criteria.Selection<?>> selections = new ArrayList<>();
        selections.add(cb.count(summaryRoot)); // index 0: total
        selections.add(cb.sum(cb.<Long>selectCase().when(overdueCondition, 1L).otherwise(0L))); // index 1: overdue

        TicketStatus[] statuses = TicketStatus.values();
        for (TicketStatus status : statuses) {
            selections.add(cb.sum(cb.<Long>selectCase()
                    .when(cb.equal(summaryRoot.get("status"), status), 1L)
                    .otherwise(0L)));
        }

        summaryQuery.multiselect(selections);
        summaryQuery.where(filters);

        Tuple row = em.createQuery(summaryQuery).getSingleResult();
        long totalTickets = getCount(row, 0);
        long overdueTickets = getCount(row, 1);

        Map<TicketStatus, Long> statusCounts = new EnumMap<>(TicketStatus.class);
        for (int i = 0; i < statuses.length; i++) {
            statusCounts.put(statuses[i], getCount(row, 2 + i));
        }

        TicketReportSummaryResponse summaryResponse = new TicketReportSummaryResponse(
                query.filter().fromDate(),
                query.filter().toDate(),
                BANGKOK_ZONE.getId(),
                generatedAt,
                totalTickets,
                overdueTickets,
                statusCounts
        );

        var page = query.pageable();
        List<TicketSummaryResponse> content = page.getOffset() >= totalTickets ? List.of()
                : summaries.resolvePage(fetchTickets(query.filter(), Math.toIntExact(page.getOffset()), page.getPageSize()));
        int totalPages = (int) Math.ceil((double) totalTickets / page.getPageSize());
        return new TicketReportResponse(summaryResponse,
                new PageResponse<>(content, page.getPageNumber(), page.getPageSize(), totalTickets, totalPages));
    }

    public ExportResult exportReport(TicketReportFilter filter) {
        OffsetDateTime generatedAt = clock.instant().atZone(BANGKOK_ZONE).toOffsetDateTime();
        CriteriaBuilder cb = em.getCriteriaBuilder();
        CriteriaQuery<Long> countQuery = cb.createQuery(Long.class);
        Root<Ticket> root = countQuery.from(Ticket.class);
        countQuery.select(cb.count(root)).where(buildPredicate(cb, root, filter));
        checkExportSize(em.createQuery(countQuery).getSingleResult());

        // Check one extra row in case a new ticket arrived after the count.
        List<Ticket> tickets = fetchTickets(filter, 0, MAX_EXPORT_LIMIT + 1);
        checkExportSize(tickets.size());
        byte[] csvBytes = csvExporter.export(summaries.resolveForExport(tickets));
        String filename = String.format("ticket-report_%s_to_%s_%s_ICT.csv",
                filter.fromDate(), filter.toDate(),
                generatedAt.format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")));
        return new ExportResult(filename, csvBytes);
    }

    private static void checkExportSize(long total) {
        if (total > MAX_EXPORT_LIMIT) {
            throw new BusinessRuleException(
                    "The export query matches " + total + " tickets, exceeding the maximum limit of "
                            + MAX_EXPORT_LIMIT + " tickets. Please narrow your date range or filters.");
        }
    }

    private List<Ticket> fetchTickets(TicketReportFilter filter, int offset, int limit) {
        CriteriaBuilder cb = em.getCriteriaBuilder();
        CriteriaQuery<Ticket> query = cb.createQuery(Ticket.class);
        Root<Ticket> root = query.from(Ticket.class);
        root.fetch("category");
        query.where(buildPredicate(cb, root, filter));
        query.orderBy(cb.desc(root.get("createdAt")), cb.asc(root.get("id")));
        return em.createQuery(query).setFirstResult(offset).setMaxResults(limit).getResultList();
    }

    private static Predicate buildPredicate(CriteriaBuilder cb, Root<Ticket> root, TicketReportFilter filter) {
        OffsetDateTime start = filter.fromDate().atStartOfDay(BANGKOK_ZONE).toOffsetDateTime();
        OffsetDateTime end = filter.toDate().plusDays(1).atStartOfDay(BANGKOK_ZONE).toOffsetDateTime();
        List<Predicate> predicates = new ArrayList<>();
        predicates.add(cb.greaterThanOrEqualTo(root.get("createdAt"), start));
        predicates.add(cb.lessThan(root.get("createdAt"), end));
        if (filter.locationId() != null) {
            predicates.add(cb.equal(root.get("locationId"), filter.locationId()));
        }
        if (filter.priority() != null) {
            predicates.add(cb.equal(root.get("priority"), filter.priority()));
        }
        return cb.and(predicates.toArray(Predicate[]::new));
    }

    private static long getCount(Tuple row, int index) {
        if (row == null) return 0;
        Number num = (Number) row.get(index);
        return num == null ? 0 : num.longValue();
    }
}
