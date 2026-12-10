package org.ticket.office.web.dto;

import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;

/**
 * Входящий JSON для POST /api/tickets (аналог CreateSubscriptionRequest).
 * ConcertTicket абстрактный, поэтому Jackson не может создать его напрямую — принимаем «плоский» DTO,
 * а нужного наследника создаёт контроллер.
 */
@Data
@NoArgsConstructor
public class CreateTicketRequest {
    private String email;
    private String phone;
    private String ownerName;
    private String type;          // "INDIVIDUAL" (или "USER") / "CORPORATE"
    private String eventName;
    private String zoneType;      // DanceFloor / FanZone / VIP
    private double baseCost;
    private int seatsCount = 1;   // для CORPORATE
    private List<OptionRequest> options = new ArrayList<>();
    private String promoCode;     // необязательно
    private double promoDiscount; // скидка промокода, %
    private double balance;       // стартовая сумма на счёте
}
