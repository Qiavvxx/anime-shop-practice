package ru.mirea.animeshop;

import ru.mirea.animeshop.data.ShopDatabase;
import ru.mirea.animeshop.delivery.CourierDelivery;
import ru.mirea.animeshop.delivery.PickupDelivery;
import ru.mirea.animeshop.model.CartItem;
import ru.mirea.animeshop.model.Customer;
import ru.mirea.animeshop.payment.DemoPaymentGateway;
import ru.mirea.animeshop.service.CatalogService;
import ru.mirea.animeshop.service.OrderService;
import ru.mirea.animeshop.service.PaymentService;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.List;
import java.util.Scanner;

public final class Main {
    private Main() {
    }

    public static void main(String[] args) {
        String mode = args.length == 0 ? "--menu" : args[0];
        if (args.length > 1 || !List.of("--menu", "--reset-demo", "--status").contains(mode)) {
            System.out.println("Использование: bash run.sh [--menu | --reset-demo | --status | --test]");
            return;
        }
        ShopDatabase database = new ShopDatabase(Path.of("data", "anime-shop.db"));
        database.initialize();
        CatalogService catalog = new CatalogService(database);
        OrderService orders = new OrderService(database);
        PaymentService payments = new PaymentService(database);

        if ("--reset-demo".equals(mode)) {
            database.resetDemoData();
            System.out.println("Демонстрационные данные восстановлены.");
            demonstrate(catalog, orders, payments);
            System.out.println("База данных сохранена: " + database.getDatabasePath());
        } else {
            database.seedDemoDataIfEmpty();
            if ("--status".equals(mode)) {
                ConsoleMenu.printStatus(catalog, orders);
            } else {
                try (Scanner input = new Scanner(System.in)) {
                    new ConsoleMenu(catalog, orders, payments, input).run();
                }
            }
        }
    }

    private static void demonstrate(CatalogService catalog, OrderService orders, PaymentService payments) {
        Customer customer = new Customer(501, "Покупатель №501");
        System.out.println("Найдено доступных товаров по запросу «Наруто»: "
                + catalog.searchProducts("наруто", null, null, true).size());

        ShopDatabase.OrderReceipt paid = orders.createOrder(customer,
                List.of(new CartItem(1001, 1), new CartItem(1002, 2)),
                new CourierDelivery(new BigDecimal("450.00")));
        System.out.println("Заказ №" + paid.id() + ": " + paid.total().toPlainString()
                + " руб.; статус «" + paid.status().getLabel() + "»");
        var paidStatus = payments.processPayment(paid.id(), new DemoPaymentGateway(true));
        System.out.println("После успешной оплаты: «" + paidStatus.getLabel()
                + "»; фигурок доступно: " + orders.getInventory(1001).availableQuantity());
        var shipped = orders.shipOrder(paid.id(), "DEMO-1001");
        System.out.println("Заказ №" + paid.id() + ": «" + shipped.getLabel()
                + "»; трек-номер " + orders.getOrder(paid.id()).trackingNumber());
        var completed = orders.completeOrder(paid.id());
        System.out.println("Заказ №" + paid.id() + ": «" + completed.getLabel() + "»");

        ShopDatabase.OrderReceipt rejected = orders.createOrder(customer,
                List.of(new CartItem(1003, 1)), new PickupDelivery());
        var rejectedStatus = payments.processPayment(rejected.id(), new DemoPaymentGateway(false));
        System.out.println("После отклонения оплаты заказа №" + rejected.id() + ": «"
                + rejectedStatus.getLabel() + "»; брелоков доступно: "
                + orders.getInventory(1003).availableQuantity());
    }
}
