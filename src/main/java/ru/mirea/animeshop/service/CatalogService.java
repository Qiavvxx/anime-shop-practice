package ru.mirea.animeshop.service;

import ru.mirea.animeshop.data.ShopDatabase;

import java.util.List;
import java.util.Objects;

/**
 * Application-level catalog operations backed by the persistent store.
 */
public final class CatalogService {
    private final ShopDatabase database;

    public CatalogService(ShopDatabase database) {
        this.database = Objects.requireNonNull(database, "База данных не задана.");
    }

    public List<ShopDatabase.Lookup> getCategories() {
        return database.getCategories();
    }

    public List<ShopDatabase.Lookup> getFranchises() {
        return database.getFranchises();
    }

    public List<ShopDatabase.ProductSnapshot> searchProducts(
            String query,
            Integer categoryId,
            Integer franchiseId,
            boolean availableOnly
    ) {
        return database.searchProducts(query, categoryId, franchiseId, availableOnly);
    }
}
