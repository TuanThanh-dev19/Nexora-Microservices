package com.nexora.notification.repository;

import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.repository.Repository;

import com.nexora.notification.document.NotificationDocument;

public interface NotificationRepository extends Repository<NotificationDocument, String> {

    Optional<NotificationDocument> findByIdAndRecipientId(String id, Long recipientId);

    Page<NotificationDocument> findByRecipientId(Long recipientId, Pageable pageable);

    Page<NotificationDocument> findByRecipientIdAndReadAtIsNull(Long recipientId, Pageable pageable);

    long countByRecipientIdAndReadAtIsNull(Long recipientId);
}
