package org.ticket.office.web.dto;

/**
 * Единый формат ошибки: {"error": "текст", "status": 404}.
 */
public record ErrorResponse(String error, int status) {
}
