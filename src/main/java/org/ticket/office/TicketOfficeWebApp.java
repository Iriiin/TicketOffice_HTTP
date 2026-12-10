package org.ticket.office;

import com.fasterxml.jackson.core.JsonProcessingException;
import io.javalin.Javalin;
import io.javalin.http.Context;
import io.javalin.http.ExceptionHandler;
import org.ticket.office.billing.TicketOffice;
import org.ticket.office.data.TicketDataGenerator;
import org.ticket.office.exception.DataAccessException;
import org.ticket.office.exception.DuplicateTicketException;
import org.ticket.office.exception.InsufficientFundsException;
import org.ticket.office.exception.InvalidEmailException;
import org.ticket.office.exception.InvalidPassException;
import org.ticket.office.exception.InvalidPhoneException;
import org.ticket.office.exception.InvalidPromoCodeException;
import org.ticket.office.exception.InvalidTicketException;
import org.ticket.office.exception.PassExpiredException;
import org.ticket.office.exception.PromoCodeExpiredException;
import org.ticket.office.exception.TicketNotFoundException;
import org.ticket.office.repository.TicketRepository;
import org.ticket.office.service.impl.EmailNotification;
import org.ticket.office.web.TicketController;
import org.ticket.office.web.dto.ErrorResponse;

import java.util.List;

/**
 * Веб-сервер TicketOffice (аналог SkyServiceWebApp): REST API на Javalin, порт 8080.
 * Порт можно передать аргументом: java -jar target/ticketoffice-4.0.jar 8081
 */
public class TicketOfficeWebApp {

    private static final String JDBC_URL = "jdbc:h2:./data/ticketoffice_db";
    private static final String DB_USER = "sa";
    private static final String DB_PASSWORD = "";
    private static final int DEFAULT_PORT = 8080;

    public static void main(String[] args) {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : DEFAULT_PORT;

        // 1. Слои данных и бизнес-логики — те же, что в консольной и оконной версиях
        TicketRepository repository = new TicketRepository(JDBC_URL, DB_USER, DB_PASSWORD);
        repository.initDatabase();
        TicketOffice office = new TicketOffice(new EmailNotification(), repository);
        if (office.getRegisteredCount() == 0) {
            new TicketDataGenerator(42).fill(office, 20);
            System.out.println("База была пуста: добавлено 20 демо-покупателей");
        }

        TicketController controller = new TicketController(office);

        // 2. Сервер: ответы по умолчанию в JSON
        Javalin app = Javalin.create(config -> config.http.defaultContentType = "application/json; charset=utf-8");

        // 3. Маршруты (эндпоинты). /vip объявлен раньше /{email}, иначе «vip» приняли бы за email
        app.get("/api/tickets", controller::getAll);
        app.get("/api/tickets/vip", controller::getVip);
        app.get("/api/tickets/{email}", controller::getOne);
        app.post("/api/tickets", controller::create);
        app.post("/api/billing/pay", controller::pay);
        app.post("/api/billing/pay-all", controller::payAll);
        app.get("/api/stats", controller::stats);

        // 4. Исключения -> HTTP-статусы. Javalin выбирает самый точный обработчик по иерархии классов
        registerExceptionMapping(app);

        app.start(port);
        Runtime.getRuntime().addShutdownHook(new Thread(app::stop));
        System.out.println("TicketOffice REST API запущен: http://localhost:" + port + "/api/tickets");
    }

    private static void registerExceptionMapping(Javalin app) {
        // 400 Bad Request — клиент прислал некорректные данные
        ExceptionHandler<Exception> badRequest = (e, ctx) -> error(ctx, 400, e.getMessage());
        List<Class<? extends Exception>> clientErrors = List.of(
                InvalidTicketException.class, InvalidEmailException.class, InvalidPhoneException.class,
                InvalidPassException.class, InvalidPromoCodeException.class,
                PassExpiredException.class, PromoCodeExpiredException.class,
                IllegalArgumentException.class, UnsupportedOperationException.class);
        clientErrors.forEach(type -> app.exception(type, badRequest));

        // 400 — тело запроса не является корректным JSON или содержит неизвестные поля
        app.exception(JsonProcessingException.class, (e, ctx) ->
                error(ctx, 400, "Некорректный JSON: " + e.getOriginalMessage()));

        // 404 Not Found — такого покупателя нет
        app.exception(TicketNotFoundException.class, (e, ctx) -> error(ctx, 404, e.getMessage()));

        // 409 Conflict — запрос противоречит текущему состоянию данных
        app.exception(DuplicateTicketException.class, (e, ctx) -> error(ctx, 409, e.getMessage()));
        app.exception(IllegalStateException.class, (e, ctx) -> error(ctx, 409, e.getMessage()));

        // 402 Payment Required — не хватает денег на счёте
        app.exception(InsufficientFundsException.class, (e, ctx) -> error(ctx, 402, e.getMessage()));

        // 500 Internal Server Error — ошибка на стороне сервера или базы данных
        app.exception(DataAccessException.class, (e, ctx) ->
                error(ctx, 500, "Ошибка базы данных: " + e.getMessage()));
        app.exception(Exception.class, (e, ctx) -> {
            e.printStackTrace(); // подробности — в консоль сервера, клиенту — короткое сообщение
            error(ctx, 500, "Внутренняя ошибка сервера: " + e.getMessage());
        });
    }

    private static void error(Context ctx, int status, String message) {
        ctx.status(status).json(new ErrorResponse(message, status));
    }
}
