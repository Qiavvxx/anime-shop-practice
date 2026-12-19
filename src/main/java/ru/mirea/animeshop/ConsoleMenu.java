package ru.mirea.animeshop;

import ru.mirea.animeshop.data.ShopDatabase;
import ru.mirea.animeshop.delivery.CourierDelivery;
import ru.mirea.animeshop.delivery.DeliveryMethod;
import ru.mirea.animeshop.delivery.PickupDelivery;
import ru.mirea.animeshop.model.CartItem;
import ru.mirea.animeshop.model.Customer;
import ru.mirea.animeshop.model.OrderStatus;
import ru.mirea.animeshop.payment.DemoPaymentGateway;
import ru.mirea.animeshop.service.CatalogService;
import ru.mirea.animeshop.service.OrderService;
import ru.mirea.animeshop.service.PaymentService;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Scanner;

/** Консольный интерфейс сотрудника учебного магазина. */
public final class ConsoleMenu {
    private final CatalogService catalog;
    private final OrderService orders;
    private final PaymentService payments;
    private final Scanner input;

    public ConsoleMenu(CatalogService catalog, OrderService orders, PaymentService payments, Scanner input) {
        this.catalog = catalog;
        this.orders = orders;
        this.payments = payments;
        this.input = input;
    }

    public void run() {
        System.out.println("Интернет-магазин аниме-мерча");
        while (true) {
            System.out.println("""

                    1 — Поиск товаров
                    2 — Оформить заказ
                    3 — Обработать оплату
                    4 — Передать в доставку
                    5 — Завершить заказ
                    6 — Остатки и список заказов
                    7 — Найти заказ по номеру
                    0 — Выход""");
            try {
                switch (read("Выберите действие: ")) {
                    case "1" -> search();
                    case "2" -> createOrder();
                    case "3" -> pay();
                    case "4" -> ship();
                    case "5" -> complete();
                    case "6" -> printStatus(catalog, orders);
                    case "7" -> showOrder(positiveLong("Номер заказа: "));
                    case "0" -> {
                        System.out.println("Работа завершена. Данные сохранены.");
                        return;
                    }
                    default -> System.out.println("Выберите пункт от 0 до 7.");
                }
            } catch (NoSuchElementException exception) {
                System.out.println("\nВвод завершён.");
                return;
            } catch (NumberFormatException exception) {
                System.out.println("Ошибка: введите целое число в допустимом диапазоне.");
            } catch (IllegalArgumentException | IllegalStateException | ArithmeticException exception) {
                System.out.println("Ошибка: " + exception.getMessage());
            }
        }
    }

    private void search() {
        String query = read("Название или франшиза (Enter — все): ");
        Integer category = chooseLookup("Категории", catalog.getCategories());
        Integer franchise = chooseLookup("Франшизы", catalog.getFranchises());
        boolean availableOnly = yesNo("Только в наличии? (1 — да, 0 — нет): ");
        printProducts(catalog.searchProducts(query, category, franchise, availableOnly));
    }

    private Integer chooseLookup(String title, List<ShopDatabase.Lookup> values) {
        System.out.println(title + ":");
        System.out.println("0 — все");
        for (ShopDatabase.Lookup value : values) {
            System.out.println(value.id() + " — " + value.name());
        }
        int id = Integer.parseInt(read("Введите номер: "));
        if (id == 0) {
            return null;
        }
        if (values.stream().noneMatch(value -> value.id() == id)) {
            throw new IllegalArgumentException("Такого значения нет в справочнике.");
        }
        return id;
    }

    private void createOrder() {
        List<ShopDatabase.ProductSnapshot> products = catalog.searchProducts("", null, null, true);
        printProducts(products);
        if (products.isEmpty()) {
            return;
        }
        List<CartItem> cart = new ArrayList<>();
        while (true) {
            int productId = Integer.parseInt(read("Код товара (0 — закончить корзину): "));
            if (productId == 0) {
                break;
            }
            int quantity = positiveInt("Количество: ");
            cart.add(new CartItem(productId, quantity));
        }
        if (cart.isEmpty()) {
            throw new IllegalArgumentException("Корзина пуста.");
        }
        String id = read("Код покупателя (Enter — 501): ");
        int customerId = id.isEmpty() ? 501 : Integer.parseInt(id);
        String name = read("Имя получателя (Enter — Покупатель №" + customerId + "): ");
        Customer customer = new Customer(customerId, name.isEmpty() ? "Покупатель №" + customerId : name);
        DeliveryMethod delivery = switch (read("Получение: 1 — курьер (450 руб.), 2 — самовывоз: ")) {
            case "1" -> new CourierDelivery(new BigDecimal("450.00"));
            case "2" -> new PickupDelivery();
            default -> throw new IllegalArgumentException("Выберите способ получения 1 или 2.");
        };
        ShopDatabase.OrderReceipt receipt = orders.createOrder(customer, cart, delivery);
        System.out.println("Создан заказ №" + receipt.id() + ": " + receipt.total().toPlainString()
                + " руб.; «" + receipt.status().getLabel() + "».");
        showOrder(receipt.id());
    }

    private void pay() {
        long id = positiveLong("Номер заказа: ");
        boolean accepted = yesNo("Результат учебной оплаты (1 — принята, 0 — отклонена): ");
        printNewStatus(id, payments.processPayment(id, new DemoPaymentGateway(accepted)));
    }

    private void ship() {
        long id = positiveLong("Номер заказа: ");
        String trackingNumber = read("Трек-номер: ");
        printNewStatus(id, orders.shipOrder(id, trackingNumber));
    }

    private void complete() {
        long id = positiveLong("Номер заказа: ");
        printNewStatus(id, orders.completeOrder(id));
    }

    private void printNewStatus(long id, OrderStatus status) {
        System.out.println("Заказ №" + id + ": «" + status.getLabel() + "».");
        printOrder(orders.getOrder(id));
    }

    private void showOrder(long id) {
        ShopDatabase.OrderSnapshot order = orders.getOrder(id);
        printOrder(order);
        System.out.println("Получатель: " + order.recipientName() + " (покупатель №" + order.customerId() + ")");
        for (ShopDatabase.OrderItemSnapshot item : orders.getOrderItems(id)) {
            System.out.println("  " + item.name() + " × " + item.quantity() + " по "
                    + item.unitPrice().toPlainString() + " руб.");
        }
        System.out.println("Стоимость получения: " + order.deliveryCost().toPlainString() + " руб.");
    }

    public static void printStatus(CatalogService catalog, OrderService orders) {
        System.out.println("Товары и остатки:");
        printProducts(catalog.searchProducts("", null, null, false));
        System.out.println("Последние заказы:");
        List<ShopDatabase.OrderSnapshot> recent = orders.getRecentOrders(10);
        if (recent.isEmpty()) {
            System.out.println("Заказов пока нет.");
        }
        recent.forEach(ConsoleMenu::printOrder);
    }

    private static void printProducts(List<ShopDatabase.ProductSnapshot> products) {
        if (products.isEmpty()) {
            System.out.println("Товары не найдены.");
        }
        for (ShopDatabase.ProductSnapshot product : products) {
            System.out.println(product.id() + " — " + product.name() + " | "
                    + product.price().toPlainString() + " руб. | доступно "
                    + product.availableQuantity() + " из " + product.stockQuantity());
        }
    }

    private static void printOrder(ShopDatabase.OrderSnapshot order) {
        String tracking = order.trackingNumber() == null ? "" : "; трек-номер " + order.trackingNumber();
        System.out.println("№" + order.id() + " | " + order.status() + " ("
                + OrderStatus.valueOf(order.status()).getLabel() + ") | "
                + order.total().toPlainString() + " руб. | " + order.deliveryMethod() + tracking);
    }

    private String read(String prompt) {
        System.out.print(prompt);
        return input.nextLine().strip();
    }

    private boolean yesNo(String prompt) {
        return switch (read(prompt)) {
            case "1" -> true;
            case "0" -> false;
            default -> throw new IllegalArgumentException("Введите 1 или 0.");
        };
    }

    private int positiveInt(String prompt) {
        int value = Integer.parseInt(read(prompt));
        if (value <= 0) {
            throw new IllegalArgumentException("Число должно быть положительным.");
        }
        return value;
    }

    private long positiveLong(String prompt) {
        long value = Long.parseLong(read(prompt));
        if (value <= 0) {
            throw new IllegalArgumentException("Число должно быть положительным.");
        }
        return value;
    }
}
