package com.nexora.notification;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.data.mongodb.core.MongoTemplate;

import com.nexora.common.exception.InvalidPaginationException;
import com.nexora.notification.repository.NotificationRepository;
import com.nexora.notification.service.NotificationService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class NotificationServiceTest {
    private final NotificationRepository repository = mock(NotificationRepository.class);
    private final MongoTemplate mongo = mock(MongoTemplate.class);
    private final NotificationService service = new NotificationService(repository, mongo);

    @ParameterizedTest
    @CsvSource({"-1,20", "0,0", "0,-1", "0,101"})
    void rejectsInvalidPaginationBeforeQueryingMongo(int page, int size) {
        assertThatThrownBy(() -> service.getNotifications(5, page, size, true))
                .isInstanceOf(InvalidPaginationException.class);
        verifyNoInteractions(repository, mongo);
    }

    @Test
    void usesReadTimestampAndRecipientForUnreadCount() {
        when(repository.countByRecipientIdAndReadAtIsNull(5L)).thenReturn(9L);
        assertThat(service.getUnreadCount(5)).isEqualTo(9);
    }
}
