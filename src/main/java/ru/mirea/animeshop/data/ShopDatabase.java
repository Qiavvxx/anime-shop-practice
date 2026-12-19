package ru.mirea.animeshop.data;

import ru.mirea.animeshop.delivery.DeliveryMethod;
import ru.mirea.animeshop.model.CartItem;
import ru.mirea.animeshop.model.Customer;
import ru.mirea.animeshop.model.OrderStatus;
import ru.mirea.animeshop.model.PaymentStatus;
import ru.mirea.animeshop.payment.PaymentGateway;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Persistent SQLite storage and transactional operations for the shop demo.
 */
public final class ShopDatabase {
    private final Path databasePath;

    public ShopDatabase(Path databasePath) {
        this.databasePath = Objects.requireNonNull(databasePath, "Путь к базе данных обязателен.")
                .toAbsolutePath()
                .normalize();
    }

    public void initialize() {
        try {
            Path parent = databasePath.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Class.forName("org.sqlite.JDBC");
            try (Connection connection = open(); Statement statement = connection.createStatement()) {
                int version;
                try (ResultSet rows = statement.executeQuery("PRAGMA user_version")) {
                    version = rows.next() ? rows.getInt(1) : 0;
                }
                if (version > 2) {
                    throw new IllegalStateException("База создана более новой версией программы.");
                }
                boolean oldOrders;
                try (ResultSet rows = statement.executeQuery(
                        "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = 'store_order'")) {
                    oldOrders = version < 2 && rows.next();
                }
                // Для замены таблицы временно отключаем внешние ключи только на этом соединении.
                if (oldOrders) {
                    statement.execute("PRAGMA foreign_keys = OFF");
                }
                connection.setAutoCommit(false);
                try {
                    if (oldOrders) {
                        executeSqlResource(statement, "/db/migrate_v2.sql");
                    }
                    executeSqlResource(statement, "/db/schema.sql");
                    try (ResultSet rows = statement.executeQuery("PRAGMA foreign_key_check")) {
                        if (rows.next()) {
                            throw new IllegalStateException("Нарушена ссылочная целостность базы.");
                        }
                    }
                    statement.execute("PRAGMA user_version = 2");
                    connection.commit();
                } catch (IOException | SQLException | RuntimeException exception) {
                    connection.rollback();
                    throw exception;
                }
                // Соединение закроется. Все рабочие соединения включают внешние ключи.
            }
        } catch (ClassNotFoundException exception) {
            throw new IllegalStateException("Не загружен драйвер SQLite JDBC.", exception);
        } catch (IOException | SQLException exception) {
            throw new IllegalStateException("Не удалось подготовить базу данных " + databasePath, exception);
        }
    }

    private static void executeSqlResource(Statement statement, String resource)
            throws IOException, SQLException {
        try (InputStream input = ShopDatabase.class.getResourceAsStream(resource)) {
            if (input == null) {
                throw new IllegalStateException("Не найден файл " + resource);
            }
            String script = new String(input.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            for (String sql : script.split(";")) {
                if (!sql.isBlank()) {
                    statement.execute(sql);
                }
            }
        }
    }

    public void seedDemoDataIfEmpty() {
        inTransaction(connection -> {
            try (Statement statement = connection.createStatement();
                 ResultSet result = statement.executeQuery("SELECT COUNT(*) FROM product")) {
                if (result.next() && result.getInt(1) > 0) {
                    return null;
                }
            }

            try (Statement statement = connection.createStatement()) {
                statement.executeUpdate("INSERT INTO category(category_id, name) VALUES "
                        + "(1, 'Фигурки'), (2, 'Манга'), (3, 'Брелоки')");
                statement.executeUpdate("INSERT INTO franchise(franchise_id, name) VALUES "
                        + "(1, 'Наруто'), (2, 'Магическая битва')");
                statement.executeUpdate("INSERT INTO customer(customer_id, full_name) VALUES "
                        + "(501, 'Покупатель №501')");
            }
            try (PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO product(
                        product_id, sku, name, search_text, category_id, franchise_id,
                        unit_price_cents, stock_qty, reserved_qty, active
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 0, 1)
                    """)) {
                addDemoProduct(statement, 1001, "ANI-FIG-1001", "Фигурка Наруто",
                        "фигурка наруто", 1, 1, 349000, 3);
                addDemoProduct(statement, 1002, "ANI-MAN-1002", "Манга Наруто, том 1",
                        "манга наруто том 1", 2, 1, 69000, 8);
                addDemoProduct(statement, 1003, "ANI-KEY-1003", "Брелок Годжо",
                        "брелок годжо магическая битва", 3, 2, 49000, 2);
            }
            return null;
        });
    }

    public void resetDemoData() {
        inTransaction(connection -> {
            try (Statement statement = connection.createStatement()) {
                statement.executeUpdate("DELETE FROM payment");
                statement.executeUpdate("DELETE FROM order_item");
                statement.executeUpdate("DELETE FROM store_order");
                statement.executeUpdate("DELETE FROM product");
                statement.executeUpdate("DELETE FROM customer");
                statement.executeUpdate("DELETE FROM franchise");
                statement.executeUpdate("DELETE FROM category");
                statement.executeUpdate("DELETE FROM sqlite_sequence WHERE name = 'store_order'");
                statement.executeUpdate("DELETE FROM sqlite_sequence WHERE name = 'payment'");
            }
            return null;
        });
        seedDemoDataIfEmpty();
    }

    public List<ProductSnapshot> searchProducts(
            String query,
            Integer categoryId,
            Integer franchiseId,
            boolean availableOnly
    ) {
        String needle = query == null ? "" : query.strip().toLowerCase(Locale.ROOT);
        String sql = """
                SELECT p.product_id, p.name, c.name AS category_name,
                       f.name AS franchise_name, p.unit_price_cents,
                       p.stock_qty, p.reserved_qty, p.active
                FROM product p
                JOIN category c ON c.category_id = p.category_id
                LEFT JOIN franchise f ON f.franchise_id = p.franchise_id
                WHERE p.active = 1
                  AND (? = '' OR instr(p.search_text, ?) > 0)
                  AND (? IS NULL OR p.category_id = ?)
                  AND (? IS NULL OR p.franchise_id = ?)
                  AND (? = 0 OR p.stock_qty > p.reserved_qty)
                ORDER BY p.product_id
                """;
        try (Connection connection = open();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, needle);
            statement.setString(2, needle);
            setOptionalId(statement, 3, categoryId);
            setOptionalId(statement, 4, categoryId);
            setOptionalId(statement, 5, franchiseId);
            setOptionalId(statement, 6, franchiseId);
            statement.setInt(7, availableOnly ? 1 : 0);
            try (ResultSet result = statement.executeQuery()) {
                List<ProductSnapshot> products = new ArrayList<>();
                while (result.next()) {
                    products.add(new ProductSnapshot(
                            result.getInt("product_id"),
                            result.getString("name"),
                            result.getString("category_name"),
                            result.getString("franchise_name"),
                            centsToMoney(result.getLong("unit_price_cents")),
                            result.getInt("stock_qty"),
                            result.getInt("reserved_qty"),
                            result.getInt("active") == 1
                    ));
                }
                return products;
            }
        } catch (SQLException exception) {
            throw databaseError("Не удалось выполнить поиск товаров.", exception);
        }
    }

    public OrderReceipt createOrder(
            Customer customer,
            List<CartItem> cart,
            DeliveryMethod deliveryMethod
    ) {
        if (customer == null || deliveryMethod == null) {
            throw new IllegalArgumentException("Не заданы покупатель или способ доставки.");
        }
        if (cart == null || cart.isEmpty()) {
            throw new IllegalArgumentException("Корзина должна содержать хотя бы один товар.");
        }
        Map<Integer, Integer> quantities = groupCartItems(cart);
        long deliveryCost = moneyToCents(deliveryMethod.getCost(), "Стоимость доставки");

        return inTransaction(connection -> {
            ensureCustomer(connection, customer);
            List<OrderLineSnapshot> lines = new ArrayList<>();
            long goodsTotal = 0;
            for (Map.Entry<Integer, Integer> entry : quantities.entrySet()) {
                try (PreparedStatement statement = connection.prepareStatement("""
                        SELECT name, unit_price_cents, active
                        FROM product WHERE product_id = ?
                        """)) {
                    statement.setInt(1, entry.getKey());
                    try (ResultSet result = statement.executeQuery()) {
                        if (!result.next() || result.getInt("active") != 1) {
                            throw new IllegalArgumentException(
                                    "Товар с идентификатором " + entry.getKey() + " не найден или неактивен.");
                        }
                        int quantity = entry.getValue();
                        long price = result.getLong("unit_price_cents");
                        lines.add(new OrderLineSnapshot(
                                entry.getKey(), result.getString("name"), quantity, price));
                        goodsTotal = Math.addExact(goodsTotal, Math.multiplyExact(price, quantity));
                    }
                }
            }
            long total = Math.addExact(goodsTotal, deliveryCost);

            try (PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO store_order(customer_id, status, delivery_method,
                                            delivery_cost_cents, recipient_name, total_cents)
                    VALUES (?, 'AWAITING_PAYMENT', ?, ?, ?, ?)
                    """)) {
                statement.setInt(1, customer.getId());
                statement.setString(2, deliveryMethod.getName());
                statement.setLong(3, deliveryCost);
                statement.setString(4, customer.getName());
                statement.setLong(5, total);
                statement.executeUpdate();
            }
            long orderId = lastInsertedId(connection);

            for (OrderLineSnapshot line : lines) {
                try (PreparedStatement statement = connection.prepareStatement("""
                        UPDATE product
                        SET reserved_qty = reserved_qty + ?
                        WHERE product_id = ? AND active = 1
                          AND stock_qty - reserved_qty >= ?
                        """)) {
                    statement.setInt(1, line.quantity());
                    statement.setInt(2, line.productId());
                    statement.setInt(3, line.quantity());
                    if (statement.executeUpdate() != 1) {
                        throw new IllegalStateException(
                                "Недостаточно доступного остатка товара «" + line.productName() + "».");
                    }
                }
                try (PreparedStatement statement = connection.prepareStatement("""
                        INSERT INTO order_item(order_id, product_id, quantity, unit_price_cents)
                        VALUES (?, ?, ?, ?)
                        """)) {
                    statement.setLong(1, orderId);
                    statement.setInt(2, line.productId());
                    statement.setInt(3, line.quantity());
                    statement.setLong(4, line.unitPriceCents());
                    statement.executeUpdate();
                }
            }
            return new OrderReceipt(orderId, centsToMoney(total), OrderStatus.AWAITING_PAYMENT);
        });
    }

    public OrderStatus processPayment(long orderId, PaymentGateway gateway) {
        if (orderId <= 0 || gateway == null) {
            throw new IllegalArgumentException("Не заданы заказ или платёжный сервис.");
        }
        long amount = findPendingOrderAmount(orderId);
        PaymentStatus result = gateway.processPayment(centsToMoney(amount));
        if (result == null) {
            throw new IllegalStateException("Платёжный сервис не вернул результат.");
        }
        boolean accepted = result == PaymentStatus.ACCEPTED;
        String newStatus = accepted ? "PAID" : "CANCELLED";
        String paymentResult = accepted ? "ACCEPTED" : "REJECTED";

        return inTransaction(connection -> {
            String currentStatus;
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT status FROM store_order WHERE order_id = ?")) {
                statement.setLong(1, orderId);
                try (ResultSet rows = statement.executeQuery()) {
                    if (!rows.next()) {
                        throw new IllegalArgumentException("Заказ №" + orderId + " не найден.");
                    }
                    currentStatus = rows.getString("status");
                }
            }
            if (!"AWAITING_PAYMENT".equals(currentStatus)) {
                throw new IllegalStateException("Обработать можно только заказ, ожидающий оплаты.");
            }

            List<OrderLineSnapshot> lines = readOrderLines(connection, orderId);
            if (lines.isEmpty()) {
                throw new IllegalStateException("В заказе нет товарных позиций.");
            }
            for (OrderLineSnapshot line : lines) {
                String update = accepted
                        ? """
                          UPDATE product
                          SET reserved_qty = reserved_qty - ?, stock_qty = stock_qty - ?
                          WHERE product_id = ? AND reserved_qty >= ? AND stock_qty >= ?
                          """
                        : """
                          UPDATE product
                          SET reserved_qty = reserved_qty - ?
                          WHERE product_id = ? AND reserved_qty >= ?
                          """;
                try (PreparedStatement statement = connection.prepareStatement(update)) {
                    statement.setInt(1, line.quantity());
                    if (accepted) {
                        statement.setInt(2, line.quantity());
                        statement.setInt(3, line.productId());
                        statement.setInt(4, line.quantity());
                        statement.setInt(5, line.quantity());
                    } else {
                        statement.setInt(2, line.productId());
                        statement.setInt(3, line.quantity());
                    }
                    if (statement.executeUpdate() != 1) {
                        throw new IllegalStateException(
                                "Не удалось согласованно обработать резерв товара «" + line.productName() + "».");
                    }
                }
            }
            try (PreparedStatement statement = connection.prepareStatement("""
                    UPDATE store_order SET status = ?
                    WHERE order_id = ? AND status = 'AWAITING_PAYMENT'
                    """)) {
                statement.setString(1, newStatus);
                statement.setLong(2, orderId);
                if (statement.executeUpdate() != 1) {
                    throw new IllegalStateException("Состояние заказа изменилось во время обработки оплаты.");
                }
            }
            try (PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO payment(order_id, method, amount_cents, status)
                    VALUES (?, ?, ?, ?)
                    """)) {
                statement.setLong(1, orderId);
                statement.setString(2, gateway.getName());
                statement.setLong(3, amount);
                statement.setString(4, paymentResult);
                statement.executeUpdate();
            }
            return accepted ? OrderStatus.PAID : OrderStatus.CANCELLED;
        });
    }

    // Отправить можно только оплаченный курьерский заказ; номер вводится сотрудником.
    public OrderStatus shipOrder(long orderId, String trackingNumber) {
        if (orderId <= 0 || trackingNumber == null || trackingNumber.isBlank()
                || trackingNumber.strip().length() > 64) {
            throw new IllegalArgumentException("Укажите номер заказа и трек-номер (1–64 символа).");
        }
        String tracking = trackingNumber.strip();
        return inTransaction(connection -> {
            OrderSnapshot order = readOrder(connection, orderId);
            if (!"PAID".equals(order.status()) || !"Курьер".equals(order.deliveryMethod())) {
                throw new IllegalStateException("Передать в доставку можно только оплаченный курьерский заказ.");
            }
            try (PreparedStatement statement = connection.prepareStatement("""
                    UPDATE store_order SET status = 'SHIPPED', tracking_number = ?
                    WHERE order_id = ? AND status = 'PAID' AND delivery_method = 'Курьер'
                    """)) {
                statement.setString(1, tracking);
                statement.setLong(2, orderId);
                if (statement.executeUpdate() != 1) {
                    throw new IllegalStateException("Состояние заказа изменилось.");
                }
            }
            return OrderStatus.SHIPPED;
        });
    }

    // Курьерский заказ завершается после отправки, самовывоз — после оплаты.
    public OrderStatus completeOrder(long orderId) {
        if (orderId <= 0) {
            throw new IllegalArgumentException("Номер заказа должен быть положительным.");
        }
        return inTransaction(connection -> {
            OrderSnapshot order = readOrder(connection, orderId);
            boolean courier = "Курьер".equals(order.deliveryMethod()) && "SHIPPED".equals(order.status());
            boolean pickup = "Самовывоз".equals(order.deliveryMethod()) && "PAID".equals(order.status());
            if (!courier && !pickup) {
                throw new IllegalStateException("Завершить можно отправленный заказ или оплаченный самовывоз.");
            }
            try (PreparedStatement statement = connection.prepareStatement("""
                    UPDATE store_order SET status = 'COMPLETED'
                    WHERE order_id = ? AND status = ?
                    """)) {
                statement.setLong(1, orderId);
                statement.setString(2, order.status());
                if (statement.executeUpdate() != 1) {
                    throw new IllegalStateException("Состояние заказа изменилось.");
                }
            }
            return OrderStatus.COMPLETED;
        });
    }

    public OrderSnapshot getOrder(long orderId) {
        if (orderId <= 0) {
            throw new IllegalArgumentException("Номер заказа должен быть положительным.");
        }
        try (Connection connection = open()) {
            return readOrder(connection, orderId);
        } catch (SQLException exception) {
            throw databaseError("Не удалось прочитать заказ.", exception);
        }
    }

    private static OrderSnapshot readOrder(Connection connection, long orderId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT order_id, status, total_cents, delivery_method, created_at, tracking_number,
                       customer_id, recipient_name, delivery_cost_cents
                FROM store_order WHERE order_id = ?
                """)) {
            statement.setLong(1, orderId);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    throw new IllegalArgumentException("Заказ №" + orderId + " не найден.");
                }
                return orderSnapshot(result);
            }
        }
    }

    private static OrderSnapshot orderSnapshot(ResultSet result) throws SQLException {
        return new OrderSnapshot(
                result.getLong("order_id"), result.getString("status"),
                centsToMoney(result.getLong("total_cents")), result.getString("delivery_method"),
                result.getString("created_at"), result.getString("tracking_number"),
                result.getInt("customer_id"), result.getString("recipient_name"),
                centsToMoney(result.getLong("delivery_cost_cents")));
    }

    public List<OrderItemSnapshot> getOrderItems(long orderId) {
        try (Connection connection = open()) {
            readOrder(connection, orderId);
            return readOrderLines(connection, orderId).stream()
                    .map(line -> new OrderItemSnapshot(line.productId(), line.productName(),
                            line.quantity(), centsToMoney(line.unitPriceCents())))
                    .toList();
        } catch (SQLException exception) {
            throw databaseError("Не удалось прочитать позиции заказа.", exception);
        }
    }

    public List<Lookup> getCategories() {
        return readLookups("SELECT category_id, name FROM category ORDER BY category_id");
    }

    public List<Lookup> getFranchises() {
        return readLookups("SELECT franchise_id, name FROM franchise ORDER BY franchise_id");
    }

    private List<Lookup> readLookups(String sql) {
        try (Connection connection = open(); Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery(sql)) {
            List<Lookup> rows = new ArrayList<>();
            while (result.next()) {
                rows.add(new Lookup(result.getInt(1), result.getString(2)));
            }
            return rows;
        } catch (SQLException exception) {
            throw databaseError("Не удалось прочитать справочник.", exception);
        }
    }

    public InventorySnapshot getInventory(int productId) {
        try (Connection connection = open();
             PreparedStatement statement = connection.prepareStatement("""
                     SELECT name, stock_qty, reserved_qty
                     FROM product WHERE product_id = ?
                     """)) {
            statement.setInt(1, productId);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    throw new IllegalArgumentException("Товар с идентификатором " + productId + " не найден.");
                }
                return new InventorySnapshot(
                        productId,
                        result.getString("name"),
                        result.getInt("stock_qty"),
                        result.getInt("reserved_qty")
                );
            }
        } catch (SQLException exception) {
            throw databaseError("Не удалось прочитать остаток товара.", exception);
        }
    }

    public List<OrderSnapshot> getRecentOrders(int limit) {
        if (limit <= 0) {
            throw new IllegalArgumentException("Количество заказов должно быть положительным.");
        }
        try (Connection connection = open();
             PreparedStatement statement = connection.prepareStatement("""
                     SELECT order_id, status, total_cents, delivery_method, created_at, tracking_number,
                       customer_id, recipient_name, delivery_cost_cents
                     FROM store_order ORDER BY order_id DESC LIMIT ?
                     """)) {
            statement.setInt(1, limit);
            try (ResultSet result = statement.executeQuery()) {
                List<OrderSnapshot> orders = new ArrayList<>();
                while (result.next()) {
                    orders.add(orderSnapshot(result));
                }
                return orders;
            }
        } catch (SQLException exception) {
            throw databaseError("Не удалось прочитать список заказов.", exception);
        }
    }

    public int getPaymentAttemptsCount(long orderId) {
        try (Connection connection = open();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT COUNT(*) FROM payment WHERE order_id = ?")) {
            statement.setLong(1, orderId);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() ? result.getInt(1) : 0;
            }
        } catch (SQLException exception) {
            throw databaseError("Не удалось прочитать историю оплаты.", exception);
        }
    }

    public Path getDatabasePath() {
        return databasePath;
    }

    private Connection open() throws SQLException {
        Connection connection = DriverManager.getConnection("jdbc:sqlite:" + databasePath);
        try (Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA foreign_keys = ON");
            statement.execute("PRAGMA busy_timeout = 5000");
        }
        return connection;
    }

    private static void addDemoProduct(
            PreparedStatement statement,
            int id,
            String sku,
            String name,
            String searchText,
            int categoryId,
            int franchiseId,
            long priceCents,
            int stock
    ) throws SQLException {
        statement.setInt(1, id);
        statement.setString(2, sku);
        statement.setString(3, name);
        statement.setString(4, searchText);
        statement.setInt(5, categoryId);
        statement.setInt(6, franchiseId);
        statement.setLong(7, priceCents);
        statement.setInt(8, stock);
        statement.executeUpdate();
    }

    private static void ensureCustomer(Connection connection, Customer customer) throws SQLException {
        try (PreparedStatement insert = connection.prepareStatement("""
                INSERT INTO customer(customer_id, full_name) VALUES (?, ?)
                ON CONFLICT(customer_id) DO NOTHING
                """)) {
            insert.setInt(1, customer.getId());
            insert.setString(2, customer.getName());
            insert.executeUpdate();
        }
    }

    private static long lastInsertedId(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("SELECT last_insert_rowid()")) {
            if (!result.next()) {
                throw new SQLException("SQLite не вернул идентификатор заказа.");
            }
            return result.getLong(1);
        }
    }

    private long findPendingOrderAmount(long orderId) {
        try (Connection connection = open()) {
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT total_cents, status FROM store_order WHERE order_id = ?")) {
                statement.setLong(1, orderId);
                try (ResultSet result = statement.executeQuery()) {
                    if (!result.next()) {
                        throw new IllegalArgumentException("Заказ №" + orderId + " не найден.");
                    }
                    if (!"AWAITING_PAYMENT".equals(result.getString("status"))) {
                        throw new IllegalStateException("Обработать можно только заказ, ожидающий оплаты.");
                    }
                    return result.getLong("total_cents");
                }
            }
        } catch (SQLException exception) {
            throw databaseError("Не удалось прочитать сумму заказа.", exception);
        }
    }

    private static List<OrderLineSnapshot> readOrderLines(Connection connection, long orderId)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT i.product_id, p.name AS product_name, i.quantity, i.unit_price_cents
                FROM order_item i JOIN product p ON p.product_id = i.product_id
                WHERE i.order_id = ? ORDER BY i.product_id
                """)) {
            statement.setLong(1, orderId);
            try (ResultSet result = statement.executeQuery()) {
                List<OrderLineSnapshot> lines = new ArrayList<>();
                while (result.next()) {
                    lines.add(new OrderLineSnapshot(
                            result.getInt("product_id"),
                            result.getString("product_name"),
                            result.getInt("quantity"),
                            result.getLong("unit_price_cents")
                    ));
                }
                return lines;
            }
        }
    }

    private static Map<Integer, Integer> groupCartItems(List<CartItem> cart) {
        Map<Integer, Integer> grouped = new LinkedHashMap<>();
        for (CartItem item : cart) {
            if (item == null) {
                throw new IllegalArgumentException("В корзине есть пустая позиция.");
            }
            grouped.merge(item.getProductId(), item.getQuantity(), Math::addExact);
        }
        return grouped;
    }

    private static void setOptionalId(PreparedStatement statement, int parameter, Integer value)
            throws SQLException {
        if (value == null) {
            statement.setNull(parameter, java.sql.Types.INTEGER);
        } else {
            statement.setInt(parameter, value);
        }
    }

    private static long moneyToCents(BigDecimal value, String fieldName) {
        if (value == null || value.signum() < 0) {
            throw new IllegalArgumentException(fieldName + " должна быть неотрицательной.");
        }
        try {
            return value.setScale(2, RoundingMode.UNNECESSARY).movePointRight(2).longValueExact();
        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException(fieldName + " должна содержать не более двух знаков.", exception);
        }
    }

    private static BigDecimal centsToMoney(long cents) {
        return BigDecimal.valueOf(cents, 2);
    }

    private static IllegalStateException databaseError(String message, SQLException exception) {
        return new IllegalStateException(message, exception);
    }

    private <T> T inTransaction(SqlWork<T> work) {
        try (Connection connection = openForTransaction()) {
            try {
                T result = work.run(connection);
                connection.commit();
                return result;
            } catch (RuntimeException | SQLException exception) {
                try {
                    connection.rollback();
                } catch (SQLException rollbackException) {
                    exception.addSuppressed(rollbackException);
                }
                if (exception instanceof RuntimeException runtimeException) {
                    throw runtimeException;
                }
                throw databaseError("Транзакция базы данных не выполнена.", (SQLException) exception);
            }
        } catch (SQLException exception) {
            throw databaseError("Не удалось открыть транзакцию базы данных.", exception);
        }
    }

    private Connection openForTransaction() throws SQLException {
        Connection connection = open();
        connection.setAutoCommit(false);
        return connection;
    }

    @FunctionalInterface
    private interface SqlWork<T> {
        T run(Connection connection) throws SQLException;
    }

    private record OrderLineSnapshot(int productId, String productName, int quantity, long unitPriceCents) {
    }

    public record ProductSnapshot(
            int id,
            String name,
            String category,
            String franchise,
            BigDecimal price,
            int stockQuantity,
            int reservedQuantity,
            boolean active
    ) {
        public int availableQuantity() {
            return stockQuantity - reservedQuantity;
        }
    }

    public record OrderReceipt(long id, BigDecimal total, OrderStatus status) {
    }

    public record InventorySnapshot(int productId, String name, int stockQuantity, int reservedQuantity) {
        public int availableQuantity() {
            return stockQuantity - reservedQuantity;
        }
    }

    public record OrderItemSnapshot(int productId, String name, int quantity, BigDecimal unitPrice) {
    }

    public record Lookup(int id, String name) {
    }

    public record OrderSnapshot(
            long id,
            String status,
            BigDecimal total,
            String deliveryMethod,
            String createdAt,
            String trackingNumber,
            int customerId,
            String recipientName,
            BigDecimal deliveryCost
    ) {
    }
}
