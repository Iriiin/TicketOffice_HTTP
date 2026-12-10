package org.ticket.office.web;

import io.javalin.http.Context;
import lombok.RequiredArgsConstructor;
import org.ticket.office.billing.TicketOffice;
import org.ticket.office.exception.DuplicateTicketException;
import org.ticket.office.exception.InsufficientFundsException;
import org.ticket.office.exception.PassExpiredException;
import org.ticket.office.exception.PromoCodeExpiredException;
import org.ticket.office.exception.TicketNotFoundException;
import org.ticket.office.model.ConcertTicket;
import org.ticket.office.model.CorporateTicket;
import org.ticket.office.model.FanZonePass;
import org.ticket.office.model.IndividualTicket;
import org.ticket.office.model.PromoCode;
import org.ticket.office.web.dto.CreateTicketRequest;
import org.ticket.office.web.dto.OptionRequest;
import org.ticket.office.web.dto.PaymentRequest;
import org.ticket.office.web.dto.TicketResponse;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * REST-контроллер (аналог SubscriptionController). Принимает HTTP-запросы, вызывает только TicketOffice
 * и отдаёт JSON. К репозиторию и SQL контроллер не обращается.
 * Исключения здесь не ловятся: их превращает в HTTP-статусы TicketOfficeWebApp (app.exception).
 */
@RequiredArgsConstructor
public class TicketController {

    private static final double DEFAULT_VIP_MIN = 1000.0;
    private static final int DEFAULT_PAY_ALL_LIMIT = 10;

    private final TicketOffice office;

    /** GET /api/tickets — все покупатели, 200 OK. */
    public void getAll(Context ctx) {
        List<TicketResponse> tickets = office.findAllCustomers().entrySet().stream()
                .map(entry -> TicketResponse.from(entry.getKey(), entry.getValue()))
                .toList();
        ctx.status(200).json(tickets);
    }

    /** GET /api/tickets/{email} — один покупатель, 200 OK или 404. */
    public void getOne(Context ctx) throws TicketNotFoundException {
        String email = ctx.pathParam("email");
        ConcertTicket ticket = office.findByEmail(email);
        ctx.status(200).json(TicketResponse.from(normalize(email), ticket));
    }

    /** GET /api/tickets/vip?min=20000 — билеты дороже min (по умолчанию 1000), 200 OK. */
    public void getVip(Context ctx) {
        double min = parseDouble(ctx.queryParam("min"), "min", DEFAULT_VIP_MIN);
        List<TicketResponse> vip = office.findVipCustomers(min).entrySet().stream()
                .map(entry -> TicketResponse.from(entry.getKey(), entry.getValue()))
                .toList();
        ctx.status(200).json(vip);
    }

    /** POST /api/tickets — регистрация, 201 Created. */
    public void create(Context ctx) throws DuplicateTicketException, PassExpiredException, PromoCodeExpiredException {
        CreateTicketRequest request = ctx.bodyAsClass(CreateTicketRequest.class);
        ConcertTicket ticket = toTicket(request);

        office.registerTicket(request.getEmail(), ticket);

        String email = normalize(request.getEmail());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("message", "Билет успешно зарегистрирован");
        body.put("email", email);
        body.put("totalPrice", ticket.calculateFinalPrice());
        body.put("ticket", TicketResponse.from(email, ticket));
        ctx.status(201).json(body);
    }

    /** POST /api/billing/pay — оплата, 200 OK с суммой списания. */
    public void pay(Context ctx) throws TicketNotFoundException, InsufficientFundsException {
        PaymentRequest request = ctx.bodyAsClass(PaymentRequest.class);
        if (request.getEmail() == null || request.getEmail().isBlank()) {
            throw new IllegalArgumentException("Укажите 'email' для проведения оплаты");
        }

        ConcertTicket ticket = office.findByEmail(request.getEmail()); // чтобы узнать сумму списания
        double amount = ticket.calculateFinalPrice();
        office.processPaymentByEmail(request.getEmail());

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "PAID");
        body.put("message", "Оплата для " + normalize(request.getEmail()) + " успешно проведена");
        body.put("chargedAmount", amount);
        body.put("balanceAfter", Math.round((ticket.getBalance() - amount) * 100.0) / 100.0);
        body.put("notification", "Чек отправляется в фоновом потоке, ответ его не ждёт");
        ctx.status(200).json(body);
    }

    /** POST /api/billing/pay-all?limit=10 — массовая параллельная оплата, 200 OK. */
    public void payAll(Context ctx) {
        int limit = (int) parseDouble(ctx.queryParam("limit"), "limit", DEFAULT_PAY_ALL_LIMIT);
        long start = System.currentTimeMillis();
        Map<String, String> results = office.payAllUnpaid(limit);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("processed", results.size());
        body.put("paid", results.values().stream().filter(result -> result.startsWith("PAID")).count());
        body.put("elapsedMs", System.currentTimeMillis() - start);
        body.put("results", results);
        ctx.status(200).json(body);
    }

    /** GET /api/stats — аналитика Stream API, 200 OK. */
    public void stats(Context ctx) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("customers", office.getRegisteredCount());
        body.put("paid", office.countPaid());
        body.put("forecastRevenue", office.calculateTotalRevenue());
        body.put("paidRevenue", office.calculatePaidRevenue());
        body.put("averageCheck", office.calculateAverageCheck());
        body.put("byZone", Map.of(
                ConcertTicket.DANCE_FLOOR, office.countByZone(ConcertTicket.DANCE_FLOOR),
                ConcertTicket.FAN_ZONE, office.countByZone(ConcertTicket.FAN_ZONE),
                ConcertTicket.VIP, office.countByZone(ConcertTicket.VIP)));
        body.put("notificationsSent", office.getNotificationsSent());
        ctx.status(200).json(body);
    }

    // ======================= DTO -> модель =======================

    /**
     * Создаёт нужного наследника. Все проверки (цена, телефон, тариф, места, коды опций)
     * выполняют конструкторы модели — контроллер их не дублирует.
     */
    private ConcertTicket toTicket(CreateTicketRequest request) throws PassExpiredException, PromoCodeExpiredException {
        String type = request.getType() == null ? "" : request.getType().trim().toUpperCase(Locale.ROOT);
        ConcertTicket ticket = switch (type) {
            case "CORPORATE" -> CorporateTicket.builder()
                    .ownerName(request.getOwnerName())
                    .phone(request.getPhone())
                    .eventName(request.getEventName())
                    .baseCost(request.getBaseCost())
                    .zoneType(request.getZoneType())
                    .seatsCount(request.getSeatsCount())
                    .build();
            case "INDIVIDUAL", "USER" -> IndividualTicket.builder()
                    .ownerName(request.getOwnerName())
                    .phone(request.getPhone())
                    .eventName(request.getEventName())
                    .baseCost(request.getBaseCost())
                    .zoneType(request.getZoneType())
                    .build();
            default -> throw new IllegalArgumentException(
                    "Неизвестный тип билета '" + request.getType() + "'. Ожидается INDIVIDUAL или CORPORATE");
        };

        if (request.getOptions() != null) {
            for (OptionRequest option : request.getOptions()) {
                ticket.addOption(new FanZonePass(option.getCode(), option.getName(), option.getCost()));
            }
        }
        if (request.getPromoCode() != null && !request.getPromoCode().isBlank()) {
            ticket.applyPromo(new PromoCode(request.getPromoCode().trim().toUpperCase(Locale.ROOT),
                    request.getPromoDiscount(), null));
        }
        if (request.getBalance() > 0) {
            ticket.topUp(request.getBalance());
        }
        return ticket;
    }

    private static double parseDouble(String value, String name, double defaultValue) {
        if (value == null || value.isBlank()) {
            return defaultValue;
        }
        try {
            return Double.parseDouble(value.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Параметр '" + name + "' должен быть числом. Передано: " + value);
        }
    }

    private static String normalize(String email) {
        return email == null ? null : email.trim().toLowerCase(Locale.ROOT);
    }
}
