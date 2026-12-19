import unittest
from decimal import Decimal

from anime_shop import _sample_data, search_products, create_order, process_payment


class ShopPrototypeTest(unittest.TestCase):
    def setUp(self):
        self.products, self.franchises = _sample_data()

    def order(self, items, cost="0.00"):
        return create_order(501, items, self.products, 1, "Курьер", cost)

    def test_search_and_filters(self):
        self.assertEqual(len(search_products(self.products, self.franchises, "НАРУТО")), 2)
        self.assertEqual(len(search_products(self.products, self.franchises, category_id=1)), 1)
        self.assertEqual(len(search_products(self.products, self.franchises, franchise_id=2)), 1)

    def test_duplicate_items_and_total(self):
        order = self.order([{"product_id": 1001, "quantity": 1}] * 2, "100.00")
        self.assertEqual(order["total"], Decimal("7080.00"))
        self.assertEqual(len(order["items"]), 1)
        self.assertEqual(self.products[1001]["reserved_qty"], 2)

    def test_empty_and_unknown_product(self):
        with self.assertRaises(ValueError):
            self.order([])
        with self.assertRaises(ValueError):
            self.order([{"product_id": 9999, "quantity": 1}])

    def test_insufficient_stock_does_not_reserve(self):
        with self.assertRaises(ValueError):
            self.order([{"product_id": 1001, "quantity": 1},
                        {"product_id": 1002, "quantity": 99}])
        self.assertEqual(self.products[1001]["reserved_qty"], 0)

    def test_accepted_payment(self):
        order = self.order([{"product_id": 1001, "quantity": 1}])
        process_payment(order, self.products, True)
        self.assertEqual(order["status"], "paid")
        self.assertEqual(self.products[1001]["stock_qty"], 2)
        self.assertEqual(self.products[1001]["reserved_qty"], 0)
        with self.assertRaises(ValueError):
            process_payment(order, self.products, True)

    def test_rejected_payment(self):
        order = self.order([{"product_id": 1003, "quantity": 1}])
        process_payment(order, self.products, False)
        self.assertEqual(order["status"], "cancelled")
        self.assertEqual(self.products[1003]["stock_qty"], 2)
        self.assertEqual(self.products[1003]["reserved_qty"], 0)


if __name__ == "__main__":
    unittest.main()
