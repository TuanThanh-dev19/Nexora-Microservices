package com.nexora.notification.event;

/** Permanent failure. Only controlled reason codes may be sent to logs or DLT headers. */
final class InvalidTicketEvent extends RuntimeException {
    InvalidTicketEvent(String code) {
        super(code);
    }

    static void require(boolean valid, String code) {
        if (!valid) throw new InvalidTicketEvent(code);
    }
}
