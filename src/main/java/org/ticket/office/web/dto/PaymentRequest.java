package org.ticket.office.web.dto;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Входящий JSON для POST /api/billing/pay: {"email": "anna@mail.ru"}.
 */
@Data
@NoArgsConstructor
public class PaymentRequest {
    private String email;
}
