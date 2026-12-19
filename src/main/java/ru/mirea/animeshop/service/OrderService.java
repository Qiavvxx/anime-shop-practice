package ru.mirea.animeshop.service;

import ru.mirea.animeshop.data.ShopDatabase;
import ru.mirea.animeshop.delivery.DeliveryMethod;
import ru.mirea.animeshop.model.CartItem;
import ru.mirea.animeshop.model.Customer;
import ru.mirea.animeshop.model.OrderStatus;

import java.util.List;
import java.util.Objects;

/**
 * Application-level order operations backed by the persistent store.
 */
public final class OrderService {
    private final ShopDatabase database;

    public OrderService(ShopDatabase database) {
        this.database = Objects.requireNonNull(database, "База данных не задана.");
    }

    public ShopDatabase.OrderReceipt createOrder(
            Customer customer,
            List<CartItem> cart,
            DeliveryMethod deliveryMethod
    ) {
        return database.createOrder(customer, cart, deliveryMethod);
    }

    public OrderStatus shipOrder(long orderId, String trackingNumber) {
        return database.shipOrder(orderId, trackingNumber);
    }

    public OrderStatus completeOrder(long orderId) {
        return database.completeOrder(orderId);
    }

    public ShopDatabase.OrderSnapshot getOrder(long orderId) {
        return database.getOrder(orderId);
    }

    public List<ShopDatabase.OrderItemSnapshot> getOrderItems(long orderId) {
        return database.getOrderItems(orderId);
    }

    public ShopDatabase.InventorySnapshot getInventory(int productId) {
        return database.getInventory(productId);
    }

    public List<ShopDatabase.OrderSnapshot> getRecentOrders(int limit) {
        return database.getRecentOrders(limit);
    }
}
