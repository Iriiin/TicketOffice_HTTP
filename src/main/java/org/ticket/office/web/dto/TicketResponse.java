package org.ticket.office.web.dto;

import org.ticket.office.model.ConcertTicket;
import org.ticket.office.model.CorporateTicket;
import org.ticket.office.model.PromoCode;

import java.util.List;

/**
 * Билет в ответе сервера. Модель не отдаётся наружу напрямую: в JSON попадают только нужные клиенту поля
 * в простых типах, а внутреннее устройство модели можно менять, не ломая API.
 */
public record TicketResponse(
        String email,
        String phone,
        String ownerName,
        String type,
        String eventName,
        String zoneType,
        int seatsCount,
        List<OptionResponse> options,
        String promoCode,
        double discountPercent,
        double balance,
        boolean paid,
        double totalPrice) {

    public static TicketResponse from(String email, ConcertTicket ticket) {
        boolean corporate = ticket instanceof CorporateTicket;
        PromoCode promo = ticket.getAppliedPromo();
        List<OptionResponse> options = ticket.getAppliedOptions().stream()
                .map(option -> new OptionResponse(option.getCode(), option.getName(), option.getCost()))
                .toList();
        return new TicketResponse(
                email,
                ticket.getPhone(),
                ticket.getOwnerName(),
                corporate ? "CORPORATE" : "INDIVIDUAL",
                ticket.getEventName(),
                ticket.getZoneType(),
                corporate ? ((CorporateTicket) ticket).getSeatsCount() : 1,
                options,
                promo == null ? null : promo.getCode(),
                promo == null ? 0.0 : promo.getDiscountPercent(),
                ticket.getBalance(),
                ticket.isPaid(),
                ticket.calculateFinalPrice());
    }
}
