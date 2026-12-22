package com.nexora.ticket.service;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.nexora.catalog.CatalogClient;
import com.nexora.category.entity.AssetPolicy;
import com.nexora.category.entity.CategoryFormVersion;
import com.nexora.category.entity.FormStatus;
import com.nexora.category.entity.IncidentCategory;
import com.nexora.category.repository.FieldDefinitionRepository;
import com.nexora.category.repository.FieldOptionRepository;
import com.nexora.category.repository.IncidentCategoryRepository;
import com.nexora.common.domain.Priority;
import com.nexora.common.exception.ProblemTypes;
import com.nexora.common.exception.ResourceNotFoundException;
import com.nexora.common.sequence.TicketNumberGenerator;
import com.nexora.common.storage.FileStorageService;
import com.nexora.common.storage.FileStorageTransactionCleanup;
import com.nexora.common.storage.StoredFile;
import com.nexora.identity.IdentityClient;
import com.nexora.sla.entity.SlaPolicy;
import com.nexora.ticket.dto.request.CreateTicketRequest;
import com.nexora.ticket.dto.response.CreateTicketResponse;
import com.nexora.ticket.entity.Ticket;
import com.nexora.ticket.entity.TicketStatus;
import com.nexora.user.entity.Skill;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

@Service
public class TicketCreateService {
    private final EntityManager em;
    private final JdbcTemplate jdbc;
    private final IdentityClient identity;
    private final CatalogClient catalog;
    private final IncidentCategoryRepository categories;
    private final FieldDefinitionRepository fields;
    private final FieldOptionRepository options;
    private final TicketSubmissionValidator validator;
    private final TicketNumberGenerator numbers;
    private final FileStorageService storage;
    private final FileStorageTransactionCleanup cleanup;
    private final TicketAuditWriter audit;

    public TicketCreateService(EntityManager em, JdbcTemplate jdbc, IdentityClient identity,
            CatalogClient catalog, IncidentCategoryRepository categories,
            FieldDefinitionRepository fields, FieldOptionRepository options,
            TicketSubmissionValidator validator, TicketNumberGenerator numbers,
            FileStorageService storage, FileStorageTransactionCleanup cleanup, TicketAuditWriter audit) {
        this.em = em;
        this.jdbc = jdbc;
        this.identity = identity;
        this.catalog = catalog;
        this.categories = categories;
        this.fields = fields;
        this.options = options;
        this.validator = validator;
        this.numbers = numbers;
        this.storage = storage;
        this.cleanup = cleanup;
        this.audit = audit;
    }

    @Transactional
    public CreateTicketResponse create(Jwt jwt, CreateTicketRequest request, List<MultipartFile> files) {
        if (jwt == null) throw new BadCredentialsException("Authentication required.");
        IdentityClient.UserIdentity reporter;
        try {
            reporter = identity.get(Long.parseLong(jwt.getSubject()));
        } catch (NumberFormatException exception) {
            throw new BadCredentialsException("Invalid identity.");
        }
        if (reporter == null || !"ACTIVE".equals(reporter.status()))
            throw new BadCredentialsException("Authentication required.");
        if (!reporter.roles().contains("REQUESTER"))
            throw new AccessDeniedException("REQUESTER is required.");

        validator.validateRequest(request);
        // Category and form are local transactional references; Catalog and Identity are queried
        // through internal REST because their rows belong to other databases.
        IncidentCategory category = categories.findByIdForUpdate(request.categoryId())
                .orElseThrow(() -> new ResourceNotFoundException("Category not found."));
        if (!category.isActive())
            throw TicketSubmissionException.invalid("categoryId", "Category is inactive.");
        CategoryFormVersion form = locked(CategoryFormVersion.class, request.formVersionId());
        if (!form.getCategory().getId().equals(category.getId()))
            throw TicketSubmissionException.invalid("formVersionId", "The form belongs to another category.");
        if (form.getFormStatus() != FormStatus.PUBLISHED) throw TicketSubmissionException.stale();
        if (category.getAssetPolicy() == AssetPolicy.FORBIDDEN && form.isRequiresEquipment())
            throw TicketSubmissionException.incompatible("formVersionId");

        var references = catalog.validateTicket(request.locationId(), request.assetId());
        var location = references.location();
        var asset = references.asset();
        if (!location.active())
            throw TicketSubmissionException.invalid("locationId", "Location is inactive.");
        if (category.getAssetPolicy() == AssetPolicy.FORBIDDEN && asset != null)
            throw TicketSubmissionException.invalid("assetId", "This category forbids an asset.");
        if ((category.getAssetPolicy() == AssetPolicy.REQUIRED || form.isRequiresEquipment()) && asset == null)
            throw TicketSubmissionException.invalid("assetId", "An eligible asset is required.");
        if (asset != null && (!asset.locationId().equals(location.id())
                || !(asset.status().equals("ACTIVE") || asset.status().equals("UNDER_MAINTENANCE"))))
            throw TicketSubmissionException.invalid("assetId",
                    "Choose an eligible asset at the exact selected location.");

        Skill skill = form.getDefaultSkillId() == null ? null : locked(Skill.class, form.getDefaultSkillId());
        SlaPolicy sla = form.getDefaultSlaPolicyId() == null
                ? null : locked(SlaPolicy.class, form.getDefaultSlaPolicyId());
        if ((skill != null && !skill.isActive()) || (sla != null && !sla.isActive()))
            throw new TicketSubmissionException(HttpStatus.CONFLICT, ProblemTypes.STALE_WRITE,
                    "A configured skill or SLA is no longer active.",
                    java.util.Map.of("formVersionId", "Reload the form after its references are corrected."));

        var validated = validator.validate(form,
                fields.findByFormVersionIdOrderByDisplayOrderAscIdAsc(form.getId()),
                options.findByFieldDefinitionFormVersionIdOrderByDisplayOrderAscIdAsc(form.getId()),
                request, files);
        OffsetDateTime createdAt = OffsetDateTime.now(ZoneOffset.UTC);
        Ticket ticket = new Ticket(numbers.nextNumber(createdAt), reporter.id(), category, form,
                location.id(), asset == null ? null : asset.id(), request.title(), request.description(),
                Priority.valueOf(category.getDefaultPriority().name()),
                sla == null ? null : createdAt.plusMinutes(sla.getResolutionMinutes()), skill, createdAt);
        em.persist(ticket);
        em.flush();

        validated.answers().forEach((field, value) -> jdbc.update("""
                INSERT INTO dbo.ticket_field_values
                    (ticket_id, form_version_id, field_definition_id, value_json, created_at)
                VALUES (?, ?, ?, ?, ?)
                """, ticket.getId(), form.getId(), field.getId(), value.toString(), createdAt));
        for (int index = 0; index < files.size(); index++) {
            StoredFile stored = storage.store(files.get(index));
            cleanup.deleteOnRollback(stored.storageKey());
            var imageField = validated.imageFields().get(index);
            jdbc.update("""
                    INSERT INTO dbo.ticket_attachments
                        (ticket_id, form_version_id, field_definition_id, uploaded_by,
                         attachment_type, storage_key, original_name, content_type, size_bytes, created_at)
                    VALUES (?, ?, ?, ?, 'REPORT_EVIDENCE', ?, ?, ?, ?, ?)
                    """, ticket.getId(), form.getId(), imageField == null ? null : imageField.getId(),
                    reporter.id(), stored.storageKey(), stored.originalFilename(), stored.contentType(),
                    stored.size(), createdAt);
        }
        jdbc.update("""
                INSERT INTO dbo.ticket_status_history
                    (ticket_id, from_status, to_status, transition_action, reason, changed_by, changed_at)
                VALUES (?, NULL, ?, 'SUBMIT', NULL, ?, ?)
                """, ticket.getId(), TicketStatus.SUBMITTED.name(), reporter.id(), createdAt);
        audit.submitted(ticket, reporter.id(), files.size());
        return CreateTicketResponse.from(ticket);
    }

    private <T> T locked(Class<T> type, Long id) {
        T value = em.find(type, id, LockModeType.PESSIMISTIC_READ);
        if (value == null) throw new ResourceNotFoundException(type.getSimpleName() + " not found.");
        em.refresh(value, LockModeType.PESSIMISTIC_READ);
        return value;
    }
}
