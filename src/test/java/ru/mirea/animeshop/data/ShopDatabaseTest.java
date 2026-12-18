package ru.mirea.animeshop.data;

import ru.mirea.animeshop.delivery.CourierDelivery;
import ru.mirea.animeshop.delivery.PickupDelivery;
import ru.mirea.animeshop.model.CartItem;
import ru.mirea.animeshop.model.Customer;
import ru.mirea.animeshop.model.OrderStatus;
import ru.mirea.animeshop.payment.DemoPaymentGateway;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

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

            reopened.resetDemoData();
            check(reopened.getRecentOrders(10).isEmpty(),
                    "сброс восстанавливает чистые демонстрационные данные");
            check(reopened.getInventory(1001).stockQuantity() == 3,
                    "после сброса исходный остаток восстановлен");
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
