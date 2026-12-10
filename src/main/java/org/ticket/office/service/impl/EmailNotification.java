package org.ticket.office.service.impl;

import org.ticket.office.exception.InvalidEmailException;
import org.ticket.office.service.NotificationService;

import java.util.regex.Pattern;

/**
 * Уведомление по электронной почте.
 */
public class EmailNotification implements NotificationService {

    // имя@домен.зона, где зона — минимум 2 буквы (ru, com, info...)
    public static final Pattern EMAIL_PATTERN =
            Pattern.compile("^[\\w.+-]+@[\\w-]+(\\.[\\w-]+)*\\.[A-Za-z]{2,}$");

    @Override
    public void sendNotification(String message, String recipient) {
        if (recipient == null || !EMAIL_PATTERN.matcher(recipient).matches()) {
            throw new InvalidEmailException("Невозможно отправить письмо: некорректный адрес '" + recipient + "'");
        }
        String thread = Thread.currentThread().getName();
        System.out.println("[" + thread + "] Начинаем отправку чека...");
        imitateNetworkDelay();
        System.out.println("[EMAIL] На адрес " + recipient + " отправлено письмо: " + message);
        System.out.println("[" + thread + "] Чек успешно отправлен!");
    }

    @Override
    public String chooseRecipient(String email, String phone) {
        return email;
    }

    /**
     * Имитация медленной отправки по сети (2 секунды). Благодаря асинхронной отправке
     * в TicketOffice эта пауза не задерживает ответ на оплату.
     */
    private static void imitateNetworkDelay() {
        try {
            Thread.sleep(2000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); // восстанавливаем флаг прерывания
        }
    }
}
