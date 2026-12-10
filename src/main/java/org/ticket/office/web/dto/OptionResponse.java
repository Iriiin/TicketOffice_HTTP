package org.ticket.office.web.dto;

/**
 * Опция в ответе сервера. record: неизменяемый, Jackson превращает его в JSON по именам компонентов.
 */
public record OptionResponse(String code, String name, double cost) {
}
