package org.ticket.office.billing;

import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.ticket.office.exception.DuplicateTicketException;
import org.ticket.office.exception.InsufficientFundsException;
import org.ticket.office.exception.InvalidEmailException;
import org.ticket.office.exception.TicketNotFoundException;
import org.ticket.office.model.ConcertTicket;
import org.ticket.office.repository.TicketRepository;
import org.ticket.office.service.NotificationService;
import org.ticket.office.service.impl.EmailNotification;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

/**
 * Касса (аналог Billing). Сама данные больше не хранит: всё читает и пишет через TicketRepository.
 * Обе зависимости приходят через конструктор (Dependency Injection), его генерирует Lombok.
 */
@RequiredArgsConstructor
public class TicketOffice {

    @NonNull
    private final NotificationService notificationService;

    @NonNull
    private final TicketRepository repository;

    /** Пул из 3 фоновых потоков для отправки чеков: оплата не ждёт, пока уйдёт письмо. */
    private final ExecutorService notificationExecutor = newDaemonPool("notify", 3);

    /** Пул из 4 потоков для массовой оплаты: несколько покупателей обрабатываются одновременно. */
    private final ExecutorService paymentExecutor = newDaemonPool("payment", 4);

    /** Потокобезопасный счётчик отправленных чеков: его увеличивают сразу несколько потоков. */
    private final AtomicInteger notificationsSent = new AtomicInteger();

    // ======================= Регистрация и поиск =======================

    /**
     * Проверяет email и дубликат, затем делегирует сохранение репозиторию.
     * Билет к этому моменту уже прошёл все проверки конструктора, поэтому некорректные данные в БД не попадут.
     */
    public void registerTicket(String email, ConcertTicket ticket) throws DuplicateTicketException {
        if (ticket == null) {
            throw new IllegalArgumentException("Нельзя зарегистрировать пустой билет (null)!");
        }
        String key = normalizeEmail(email);
        if (repository.existsByEmail(key)) {
            throw new DuplicateTicketException("Покупатель с email " + key + " уже зарегистрирован!");
        }
        repository.save(key, ticket);
    }

    public ConcertTicket findByEmail(String email) throws TicketNotFoundException {
        String key = normalizeEmail(email);
        return repository.findByEmail(key)
                .orElseThrow(() -> new TicketNotFoundException(
                        "Покупатель с email " + key + " не зарегистрирован в TicketOffice!"));
    }

    public int getRegisteredCount() {
        return repository.count();
    }

    /**
     * Все покупатели: email -> билет. Нужен окну администратора, чтобы показать email в таблице.
     */
    public Map<String, ConcertTicket> findAllCustomers() {
        return repository.findAllByEmail();
    }

    public List<String> findUnpaidEmails(int limit) {
        return repository.findEmailsByPaid(false, limit);
    }

    public List<String> findEmails(int limit) {
        return repository.findEmails(limit);
    }

    // ======================= Оплата =======================

    /**
     * Поиск в БД -> расчёт -> проверка баланса -> запись оплаты в БД -> чек.
     */
    public void processPaymentByEmail(String email) throws TicketNotFoundException, InsufficientFundsException {
        String key = normalizeEmail(email);
        ConcertTicket ticket = findByEmail(key);
        if (ticket.isPaid()) {
            throw new IllegalStateException("Билет покупателя " + key + " уже оплачен!");
        }

        double price = ticket.calculateFinalPrice();
        if (ticket.getBalance() < price) {
            throw new InsufficientFundsException(String.format(
                    "У покупателя %s недостаточно средств: нужно %.2f руб., на счёте %.2f руб.",
                    ticket.getOwnerName(), price, ticket.getBalance()));
        }

        ticket.debit(price);
        ticket.setPaid(true);
        repository.updatePayment(key, ticket.getBalance(), true); // без этой строки оплата забылась бы при перезапуске

        String receipt = String.format("%s, оплата билета %s прошла успешно. Списано: %.2f руб.",
                ticket.getOwnerName(), ticket.getTicketInfo(), price);
        String recipient = notificationService.chooseRecipient(key, ticket.getPhone());

        // Отправка чека — в фоновом потоке пула; метод сразу возвращается, HTTP-ответ не ждёт 2 секунды
        CompletableFuture
                .runAsync(() -> notificationService.sendNotification(receipt, recipient), notificationExecutor)
                .thenRun(notificationsSent::incrementAndGet)
                .exceptionally(e -> {
                    System.out.println("[notify] Не удалось отправить чек для " + key + ": " + e.getMessage());
                    return null;
                });
    }

    /**
     * Массовая оплата: до limit неоплаченных билетов оплачиваются параллельно в пуле paymentExecutor.
     * Результаты собираются в ConcurrentHashMap, так как в неё пишут сразу несколько потоков.
     *
     * @return email -> результат (PAID, INSUFFICIENT_FUNDS, ...), по алфавиту
     */
    public Map<String, String> payAllUnpaid(int limit) {
        if (limit < 1) {
            throw new IllegalArgumentException("Параметр limit должен быть не меньше 1. Передано: " + limit);
        }
        Map<String, String> results = new ConcurrentHashMap<>();
        List<CompletableFuture<Void>> tasks = repository.findEmailsByPaid(false, limit).stream()
                .map(email -> CompletableFuture.runAsync(() -> results.put(email, payQuietly(email)), paymentExecutor))
                .toList();
        CompletableFuture.allOf(tasks.toArray(new CompletableFuture[0])).join(); // ждём все задачи
        return new TreeMap<>(results);
    }

    private String payQuietly(String email) {
        try {
            processPaymentByEmail(email);
            return "PAID (" + Thread.currentThread().getName() + ")";
        } catch (InsufficientFundsException e) {
            return "INSUFFICIENT_FUNDS";
        } catch (TicketNotFoundException e) {
            return "NOT_FOUND";
        } catch (IllegalStateException e) {
            return "ALREADY_PAID";
        }
    }

    public int getNotificationsSent() {
        return notificationsSent.get();
    }

    private static ExecutorService newDaemonPool(String prefix, int size) {
        AtomicInteger counter = new AtomicInteger();
        return Executors.newFixedThreadPool(size, task -> {
            Thread thread = new Thread(task, prefix + "-" + counter.incrementAndGet());
            thread.setDaemon(true); // фоновые потоки не мешают программе завершиться
            return thread;
        });
    }

    /**
     * Пополнение счёта покупателя: новое значение баланса сразу сохраняется в БД.
     */
    public void topUpBalance(String email, double amount) throws TicketNotFoundException {
        String key = normalizeEmail(email);
        ConcertTicket ticket = findByEmail(key);
        ticket.topUp(amount);
        repository.updatePayment(key, ticket.getBalance(), ticket.isPaid());
    }

    // ======================= Аналитика: Stream API по данным из БД =======================

    /**
     * VIP-покупатели вместе с email (для веб-API, где email нужен в ответе).
     */
    public Map<String, ConcertTicket> findVipCustomers(double minAmount) {
        return repository.findAllByEmail().entrySet().stream()
                .filter(entry -> entry.getValue().calculateFinalPrice() > minAmount)
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue,
                        (first, second) -> first, LinkedHashMap::new));
    }

    public List<ConcertTicket> findVipClients(double minAmount) {
        return repository.findAll().stream()
                .filter(ticket -> ticket.calculateFinalPrice() > minAmount)
                .toList();
    }

    public double calculateTotalRevenue() {
        return round(repository.findAll().stream()
                .mapToDouble(ConcertTicket::calculateFinalPrice)
                .sum());
    }

    /**
     * Фактическая выручка — только оплаченные билеты. Раньше считалась статическими полями
     * и обнулялась при каждом запуске; теперь берётся из БД и переживает перезапуск.
     */
    public double calculatePaidRevenue() {
        return round(repository.findAll().stream()
                .filter(ConcertTicket::isPaid)
                .mapToDouble(ConcertTicket::calculateFinalPrice)
                .sum());
    }

    public long countPaid() {
        return repository.findAll().stream()
                .filter(ConcertTicket::isPaid)
                .count();
    }

    public long countByZone(String zoneType) {
        String zone = ConcertTicket.normalizeZone(zoneType);
        return repository.findAll().stream()
                .filter(ticket -> ticket.getZoneType().equals(zone))
                .count();
    }

    public Map<String, List<ConcertTicket>> groupByZone() {
        return repository.findAll().stream()
                .collect(Collectors.groupingBy(ConcertTicket::getZoneType, TreeMap::new, Collectors.toList()));
    }

    public Map<String, Double> revenueByEvent() {
        return repository.findAll().stream()
                .collect(Collectors.groupingBy(ConcertTicket::getEventName, TreeMap::new,
                        Collectors.summingDouble(ConcertTicket::calculateFinalPrice)));
    }

    public List<ConcertTicket> findTopExpensive(int limit) {
        return repository.findAll().stream()
                .sorted(Comparator.comparingDouble(ConcertTicket::calculateFinalPrice).reversed())
                .limit(limit)
                .toList();
    }

    public double calculateAverageCheck() {
        return round(repository.findAll().stream()
                .mapToDouble(ConcertTicket::calculateFinalPrice)
                .average()
                .orElse(0.0));
    }

    // ======================= Служебное =======================

    private static String normalizeEmail(String email) {
        if (email == null) {
            throw new InvalidEmailException("Email не указан!");
        }
        String normalized = email.trim().toLowerCase(Locale.ROOT);
        if (!EmailNotification.EMAIL_PATTERN.matcher(normalized).matches()) {
            throw new InvalidEmailException("Некорректный email '" + email + "': нужен символ @ и доменная зона (.ru, .com...)");
        }
        return normalized;
    }

    private static double round(double value) {
        return Math.round(value * 100.0) / 100.0;
    }
}
