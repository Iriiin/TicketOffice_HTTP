package org.ticket.office.web.dto;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Опция во входящем JSON: {"code": "EARLY", "name": "Ранний вход", "cost": 800.0}.
 * Jackson создаёт объект пустым конструктором и заполняет поля сеттерами — поэтому @NoArgsConstructor и @Data.
 * Сама модель FanZonePass остаётся неизменяемой и с проверками: контроллер создаёт её из этого DTO.
 */
@Data
@NoArgsConstructor
public class OptionRequest {
    private String code;
    private String name;
    private double cost;
}
