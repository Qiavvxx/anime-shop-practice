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

public final class Main {
    private Main() {
    }

    public static void main(String[] args) {
        ShopDatabase database = new ShopDatabase(Path.of("data", "anime-shop.db"));
        database.initialize();

        if (args.length > 0 && "--reset-demo".equals(args[0])) {
            database.resetDemoData();
            System.out.println("Демонстрационные данные восстановлены.");
        } else {
            database.seedDemoDataIfEmpty();
        }

        CatalogService catalogService = new CatalogService(database);
        OrderService orderService = new OrderService(database);
        PaymentService paymentService = new PaymentService(database);

        if (args.length > 0 && "--status".equals(args[0])) {
            printStatus(catalogService, orderService);
            return;
        }
        if (args.length > 0 && !"--reset-demo".equals(args[0])) {
            System.out.println("Использование: bash run.sh [--reset-demo | --status]");
            return;
        }

        Customer customer = new Customer(501, "Покупатель №501");
        List<ShopDatabase.ProductSnapshot> found =
                catalogService.searchProducts("наруто", null, null, true);
        System.out.println("Найдено доступных товаров по запросу «Наруто»: " + found.size());

        ShopDatabase.OrderReceipt paidOrder = orderService.createOrder(
                customer,
                List.of(new CartItem(1001, 1), new CartItem(1002, 2)),
                new CourierDelivery(new BigDecimal("450.00"))
        );
        System.out.println("Заказ №" + paidOrder.id()
                + ": " + paidOrder.total().toPlainString()
                + " руб.; статус «" + paidOrder.status().getLabel() + "»");
        var paidStatus =
                paymentService.processPayment(paidOrder.id(), new DemoPaymentGateway(true));
        System.out.println("После успешной оплаты: статус «" + paidStatus.getLabel()
                + "»; фигурок доступно: " + orderService.getInventory(1001).availableQuantity());

        ShopDatabase.OrderReceipt cancelledOrder = orderService.createOrder(
                customer,
                List.of(new CartItem(1003, 1)),
                new PickupDelivery()
        );
        var cancelledStatus =
                paymentService.processPayment(cancelledOrder.id(), new DemoPaymentGateway(false));
        System.out.println("После отклонения оплаты: статус «" + cancelledStatus.getLabel()
                + "»; брелоков доступно: "
                + orderService.getInventory(1003).availableQuantity());
        System.out.println("База данных сохранена: " + database.getDatabasePath());
    }

    private static void printStatus(CatalogService catalogService, OrderService orderService) {
        System.out.println("Товары и остатки:");
        for (ShopDatabase.ProductSnapshot product :
                catalogService.searchProducts("", null, null, false)) {
            System.out.println("- " + product.name() + ": доступно "
                    + product.availableQuantity() + " из " + product.stockQuantity());
        }
        System.out.println("Последние заказы:");
        for (ShopDatabase.OrderSnapshot order : orderService.getRecentOrders(10)) {
            System.out.println("- №" + order.id() + ", " + order.status() + ", "
                    + order.total().toPlainString() + " руб., " + order.createdAt());
        }
    }
}
