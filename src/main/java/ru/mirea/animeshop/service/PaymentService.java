package ru.mirea.animeshop.service;

import ru.mirea.animeshop.data.ShopDatabase;
import ru.mirea.animeshop.model.OrderStatus;
import ru.mirea.animeshop.payment.PaymentGateway;

import java.util.Objects;

/**
 * Processes payment outcomes and persists their effect on an order.
 */
public final class PaymentService {
    private final ShopDatabase database;

    public PaymentService(ShopDatabase database) {
        this.database = Objects.requireNonNull(database, "База данных не задана.");
    }

    public OrderStatus processPayment(long orderId, PaymentGateway gateway) {
        return database.processPayment(orderId, gateway);
    }
}
