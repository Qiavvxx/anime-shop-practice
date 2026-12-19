package ru.mirea.animeshop.data;

import ru.mirea.animeshop.ConsoleMenu;
import ru.mirea.animeshop.delivery.CourierDelivery;
import ru.mirea.animeshop.delivery.PickupDelivery;
import ru.mirea.animeshop.model.CartItem;
import ru.mirea.animeshop.model.Customer;
import ru.mirea.animeshop.model.OrderStatus;
import ru.mirea.animeshop.payment.DemoPaymentGateway;

import ru.mirea.animeshop.service.CatalogService;
import ru.mirea.animeshop.service.OrderService;
import ru.mirea.animeshop.service.PaymentService;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Scanner;
import java.sql.DriverManager;
import java.sql.Statement;
import java.sql.ResultSet;

/**
 * Repeatable integration checks using a temporary SQLite database.
 */
public final class ShopDatabaseTest {
    private static int checks;

    private ShopDatabaseTest() {
    }

    public static void main(String[] args) throws Exception {
        Path directory = Files.createTempDirectory("anime-shop-test-");
        Path file = directory.resolve("test.db");
        try {
            ShopDatabase database = new ShopDatabase(file);
            database.initialize();
            database.seedDemoDataIfEmpty();

            check(database.searchProducts("наруто", null, null, true).size() == 2,
                    "поиск по русскому названию");
            check(database.searchProducts("", 1, null, false).size() == 1,
                    "фильтр по категории");
            check(database.searchProducts("", null, 2, false).size() == 1,
                    "фильтр по франшизе");

            expect(IllegalArgumentException.class,
                    () -> database.createOrder(new Customer(501, "Покупатель №501"),
                            List.of(), new PickupDelivery()),
                    "пустая корзина отклоняется");
            expect(IllegalArgumentException.class,
                    () -> database.createOrder(new Customer(501, "Покупатель №501"),
                            List.of(new CartItem(9999, 1)), new PickupDelivery()),
                    "неизвестный товар отклоняется");
            check(database.getRecentOrders(10).isEmpty(),
                    "ошибка оформления не оставляет частичный заказ");
            expect(IllegalStateException.class,
                    () -> database.createOrder(new Customer(501, "Покупатель №501"),
                            List.of(new CartItem(1001, 4)), new PickupDelivery()),
                    "заказ сверх остатка отклоняется");
            check(database.getInventory(1001).reservedQuantity() == 0,
                    "отказанный заказ не меняет резерв");
            expect(IllegalStateException.class,
                    () -> database.createOrder(new Customer(501, "Покупатель №501"),
                            List.of(new CartItem(1001, 1), new CartItem(1002, 99)),
                            new PickupDelivery()),
                    "ошибка второй позиции откатывает транзакцию целиком");
            check(database.getInventory(1001).reservedQuantity() == 0
                            && database.getRecentOrders(10).isEmpty(),
                    "частично проверенная корзина не оставляет заказ или резерв");

            ShopDatabase.OrderReceipt paid = database.createOrder(
                    new Customer(501, "Покупатель №501"),
                    List.of(new CartItem(1001, 1), new CartItem(1001, 1)),
                    new CourierDelivery(new BigDecimal("100.00")));
            check(paid.total().compareTo(new BigDecimal("7080.00")) == 0,
                    "сумма учитывает объединённые позиции и доставку");
            check(database.getInventory(1001).availableQuantity() == 1,
                    "создание заказа резервирует товар");
            check(database.processPayment(paid.id(), new DemoPaymentGateway(true)) == OrderStatus.PAID,
                    "одобрённая оплата переводит заказ в оплаченный");
            ShopDatabase.InventorySnapshot afterPaid = database.getInventory(1001);
            check(afterPaid.stockQuantity() == 1 && afterPaid.reservedQuantity() == 0,
                    "после оплаты остаток уменьшается, резерв снимается");
            check(database.getPaymentAttemptsCount(paid.id()) == 1,
                    "результат оплаты записывается");
            expect(IllegalStateException.class,
                    () -> database.processPayment(paid.id(), new DemoPaymentGateway(true)),
                    "повторная обработка оплаты отклоняется");

            ShopDatabase.OrderReceipt rejected = database.createOrder(
                    new Customer(501, "Покупатель №501"),
                    List.of(new CartItem(1003, 1)),
                    new PickupDelivery());
            check(database.processPayment(rejected.id(), new DemoPaymentGateway(false))
                            == OrderStatus.CANCELLED,
                    "отклонённая оплата отменяет заказ");
            ShopDatabase.InventorySnapshot afterRejected = database.getInventory(1003);
            check(afterRejected.stockQuantity() == 2 && afterRejected.reservedQuantity() == 0,
                    "отклонённая оплата сохраняет складской остаток");

            ShopDatabase reopened = new ShopDatabase(file);
            reopened.initialize();
            check(reopened.getRecentOrders(10).size() == 2,
                    "заказы сохраняются после повторного открытия базы");
            check(reopened.getRecentOrders(10).get(0).status().equals("CANCELLED"),
                    "статус отменённого заказа сохраняется");

            expect(IllegalStateException.class, () -> reopened.completeOrder(paid.id()),
                    "курьерский заказ нельзя завершить до отправки");
            expect(IllegalArgumentException.class, () -> reopened.shipOrder(paid.id(), "  "),
                    "пустой трек-номер отклоняется");
            expect(IllegalArgumentException.class, () -> reopened.shipOrder(paid.id(), "A".repeat(65)),
                    "слишком длинный трек-номер отклоняется");
            expect(IllegalArgumentException.class, () -> reopened.getOrder(9999),
                    "несуществующий заказ не найден");
            expect(IllegalStateException.class, () -> reopened.shipOrder(rejected.id(), "TEST-1"),
                    "отменённый заказ нельзя отправить");
            expect(IllegalStateException.class, () -> reopened.completeOrder(rejected.id()),
                    "отменённый заказ нельзя завершить");
            check(reopened.shipOrder(paid.id(), " TEST-001 ") == OrderStatus.SHIPPED,
                    "оплаченный курьерский заказ передаётся в доставку");
            check("TEST-001".equals(reopened.getOrder(paid.id()).trackingNumber()),
                    "трек-номер сохранён без внешних пробелов");
            expect(IllegalStateException.class, () -> reopened.shipOrder(paid.id(), "OTHER"),
                    "повторная отправка отклоняется");
            check(reopened.completeOrder(paid.id()) == OrderStatus.COMPLETED,
                    "отправленный заказ завершается");
            expect(IllegalStateException.class, () -> reopened.completeOrder(paid.id()),
                    "повторное завершение отклоняется");
            check(reopened.getPaymentAttemptsCount(paid.id()) == 1
                            && reopened.getInventory(1001).stockQuantity() == 1,
                    "доставка не повторяет списание товара и оплату");
            check(reopened.getOrderItems(paid.id()).size() == 1
                            && reopened.getOrderItems(paid.id()).get(0).quantity() == 2,
                    "состав заказа сохранён после доставки");

            ShopDatabase.OrderReceipt pickup = reopened.createOrder(
                    new Customer(501, "Покупатель №501"), List.of(new CartItem(1003, 1)),
                    new PickupDelivery());
            expect(IllegalStateException.class, () -> reopened.completeOrder(pickup.id()),
                    "неоплаченный самовывоз нельзя завершить");
            expect(IllegalStateException.class, () -> reopened.shipOrder(pickup.id(), "TEST-2"),
                    "неоплаченный заказ нельзя отправить");
            reopened.processPayment(pickup.id(), new DemoPaymentGateway(true));
            expect(IllegalStateException.class, () -> reopened.shipOrder(pickup.id(), "TEST-2"),
                    "самовывоз не требует курьерской отправки");
            check(reopened.completeOrder(pickup.id()) == OrderStatus.COMPLETED
                            && reopened.getOrder(pickup.id()).trackingNumber() == null,
                    "оплаченный самовывоз завершается без трек-номера");

            ShopDatabase afterDelivery = new ShopDatabase(file);
            afterDelivery.initialize();
            check("COMPLETED".equals(afterDelivery.getOrder(paid.id()).status())
                            && "TEST-001".equals(afterDelivery.getOrder(paid.id()).trackingNumber()),
                    "статус доставки и номер отправления сохраняются между запусками");
            check("COMPLETED".equals(afterDelivery.getOrder(pickup.id()).status())
                            && "CANCELLED".equals(afterDelivery.getOrder(rejected.id()).status()),
                    "самовывоз и отмена сохраняются после открытия базы");

            reopened.resetDemoData();
            check(reopened.getRecentOrders(10).isEmpty(),
                    "сброс восстанавливает чистые демонстрационные данные");
            check(reopened.getInventory(1001).stockQuantity() == 3,
                    "после сброса исходный остаток восстановлен");
            testMigration(directory.resolve("legacy.db"));
            testMenu(directory.resolve("menu.db"));
            System.out.println("Проверено сценариев: " + checks + "; ошибок: 0");
        } finally {
            try (var files = Files.walk(directory)) {
                files.sorted((left, right) -> right.compareTo(left)).forEach(path -> {
                    try {
                        Files.deleteIfExists(path);
                    } catch (Exception exception) {
                        throw new IllegalStateException("Не удалось удалить временный файл " + path, exception);
                    }
                });
            }
        }
    }

    // Проверяем обновление прежней схемы на отдельной базе с заказом и платежом.
    private static void testMigration(Path file) throws Exception {
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + file);
             Statement statement = connection.createStatement();
             var input = ShopDatabaseTest.class.getResourceAsStream("/db/schema_v1.sql")) {
            if (input == null) {
                throw new AssertionError("Не найден исходный SQL для проверки миграции.");
            }
            String oldSchema = new String(input.readAllBytes(), StandardCharsets.UTF_8);
            for (String sql : oldSchema.split(";")) {
                if (!sql.isBlank()) {
                    statement.execute(sql);
                }
            }
            statement.executeUpdate("INSERT INTO category VALUES(1, 'Фигурки')");
            statement.executeUpdate("INSERT INTO franchise VALUES(1, 'Наруто')");
            statement.executeUpdate("INSERT INTO customer(customer_id, full_name) VALUES(501, 'Покупатель №501')");
            statement.executeUpdate("""
                    INSERT INTO product(product_id, sku, name, search_text, category_id, franchise_id,
                                        unit_price_cents, stock_qty)
                    VALUES(1001, 'OLD-1', 'Фигурка Наруто', 'фигурка наруто', 1, 1, 349000, 2)
                    """);
            statement.executeUpdate("""
                    INSERT INTO store_order(order_id, customer_id, status, recipient_name,
                                            delivery_method, delivery_cost_cents, total_cents)
                    VALUES(7, 501, 'PAID', 'Покупатель №501', 'Курьер', 45000, 394000)
                    """);
            statement.executeUpdate("INSERT INTO order_item VALUES(7, 1001, 1, 349000)");
            statement.executeUpdate("""
                    INSERT INTO payment(order_id, method, amount_cents, status)
                    VALUES(7, 'Учебная оплата', 394000, 'ACCEPTED')
                    """);
            statement.executeUpdate("UPDATE sqlite_sequence SET seq=12 WHERE name='store_order'");
        }
        ShopDatabase migrated = new ShopDatabase(file);
        migrated.initialize();
        check("PAID".equals(migrated.getOrder(7).status())
                        && migrated.getOrder(7).total().compareTo(new BigDecimal("3940.00")) == 0,
                "миграция сохраняет заказ и сумму");
        check(migrated.getOrderItems(7).size() == 1
                        && migrated.getPaymentAttemptsCount(7) == 1
                        && migrated.getInventory(1001).stockQuantity() == 2,
                "миграция сохраняет позиции, платежи и остатки");
        check(migrated.shipOrder(7, "OLD-007") == OrderStatus.SHIPPED
                        && migrated.completeOrder(7) == OrderStatus.COMPLETED,
                "старый заказ можно отправить и завершить после обновления");
        check(migrated.createOrder(new Customer(501, "Покупатель №501"),
                        List.of(new CartItem(1001, 1)), new PickupDelivery()).id() > 12,
                "миграция не сбрасывает последовательность номеров заказов");
        migrated.initialize();
        check("OLD-007".equals(migrated.getOrder(7).trackingNumber()),
                "повторное открытие обновлённой базы не меняет данные");
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + file);
             Statement statement = connection.createStatement()) {
            try (ResultSet rows = statement.executeQuery("PRAGMA user_version")) {
                check(rows.next() && rows.getInt(1) == 2, "записана версия схемы");
            }
            try (ResultSet rows = statement.executeQuery("PRAGMA integrity_check")) {
                check(rows.next() && "ok".equals(rows.getString(1)), "структурная целостность после миграции");
            }
            try (ResultSet rows = statement.executeQuery("PRAGMA foreign_key_check")) {
                check(!rows.next(), "ссылочная целостность после миграции");
            }
        }
    }

    private static void testMenu(Path file) {
        ShopDatabase database = new ShopDatabase(file);
        database.initialize();
        database.seedDemoDataIfEmpty();
        // Один сквозной проход по меню: поиск, заказ, оплата, отправка и завершение.
        String commands = String.join("\n", List.of(
                "1", "Наруто", "0", "0", "1",
                "2", "1001", "1", "0", "", "", "1",
                "3", "1", "1", "4", "1", "MENU-001", "5", "1",
                "7", "1", "3", "не номер", "0")) + "\n";
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        PrintStream original = System.out;
        try (Scanner input = new Scanner(commands);
             PrintStream capture = new PrintStream(buffer, true, StandardCharsets.UTF_8)) {
            System.setOut(capture);
            new ConsoleMenu(new CatalogService(database), new OrderService(database),
                    new PaymentService(database), input).run();
        } finally {
            System.setOut(original);
        }
        String output = buffer.toString(StandardCharsets.UTF_8);
        check(output.contains("Фигурка Наруто") && output.contains("Манга Наруто")
                        && output.contains("Создан заказ №1"),
                "поиск и оформление через консольное меню");
        check("COMPLETED".equals(database.getOrder(1).status())
                        && "MENU-001".equals(database.getOrder(1).trackingNumber()),
                "сквозной сценарий меню сохраняет итог заказа");
        check(output.contains("MENU-001") && output.contains("Ошибка: введите целое число")
                        && output.contains("Работа завершена"),
                "меню показывает заказ, обрабатывает неверный ввод и завершает работу");
    }

    private static void check(boolean condition, String description) {
        checks++;
        if (!condition) {
            throw new AssertionError(description);
        }
    }

    private static void expect(Class<? extends Throwable> expected, Runnable action, String description) {
        checks++;
        try {
            action.run();
        } catch (Throwable actual) {
            if (expected.isInstance(actual)) {
                return;
            }
            throw new AssertionError(description + ": ожидалось " + expected.getSimpleName()
                    + ", получено " + actual.getClass().getSimpleName(), actual);
        }
        throw new AssertionError(description + ": исключение не возникло");
    }
}
