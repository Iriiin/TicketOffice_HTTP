# Проверка REST API TicketOffice (PowerShell, Windows)

Запуск сервера (в первом окне терминала, из папки проекта):

    mvn clean package
    java -jar target/ticketoffice-4.0.jar

Если пишет «Port already in use: 8080» — старый сервер ещё работает:

    taskkill /F /IM java.exe

Запросы (во втором окне терминала, из папки проекта). Важно писать именно `curl.exe`:

    # 1. Создать билет -> 201 Created
    curl.exe -X POST http://localhost:8080/api/tickets -H "Content-Type: application/json" -d "@http/test_ticket.json"

    # 2. Все покупатели -> 200 OK
    curl.exe http://localhost:8080/api/tickets

    # 3. Один покупатель -> 200 OK
    curl.exe http://localhost:8080/api/tickets/irina@mail.ru

    # 4. VIP дороже 20000 руб. -> 200 OK
    curl.exe "http://localhost:8080/api/tickets/vip?min=20000"

    # 5. Оплата -> 200 OK (ответ сразу, чек приходит в консоль сервера через 2 секунды)
    curl.exe -X POST http://localhost:8080/api/billing/pay -H "Content-Type: application/json" -d "@http/test_pay.json"

    # 6. Ошибки: 404 (нет такого email), 409 (повторная оплата / повторная регистрация), 400 (неверные данные)
    curl.exe -X POST http://localhost:8080/api/billing/pay -H "Content-Type: application/json" -d "@http/test_pay_unknown.json"
    curl.exe -X POST http://localhost:8080/api/billing/pay -H "Content-Type: application/json" -d "@http/test_pay.json"
    curl.exe -X POST http://localhost:8080/api/tickets -H "Content-Type: application/json" -d "@http/test_bad_ticket.json"

    # 7. Дополнительно: массовая параллельная оплата и статистика
    curl.exe -X POST "http://localhost:8080/api/billing/pay-all?limit=6"
    curl.exe http://localhost:8080/api/stats

Окно Pickme-cash по-прежнему запускается командой `mvn javafx:run`
(одновременно с сервером его лучше не запускать: оба открывают один файл базы H2).
