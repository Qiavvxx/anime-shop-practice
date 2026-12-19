"""Procedural prototype for an anime-merch online shop.

The prototype keeps products in dictionaries indexed by product_id. It models
catalog search, order validation/reservation, and the result of a payment.
Real payment and delivery services are deliberately outside this module.
"""

from __future__ import annotations

from decimal import Decimal, InvalidOperation
from typing import Iterable, Mapping, Any


CENT = Decimal("0.01")


def _money(value: Any, field_name: str) -> Decimal:
    """Return a non-negative amount with at most two decimal places."""
    if isinstance(value, bool):
        raise ValueError(f"{field_name} must be a monetary amount")
    try:
        amount = Decimal(str(value))
        rounded = amount.quantize(CENT)
    except (InvalidOperation, ValueError, TypeError):
        raise ValueError(f"{field_name} must be a monetary amount") from None
    if not amount.is_finite() or amount < 0 or amount != rounded:
        raise ValueError(f"{field_name} must be non-negative with no more than 2 decimals")
    return rounded


def _group_cart_items(items: Iterable[Mapping[str, Any]]) -> dict[int, int]:
    """Validate cart rows and combine repeated product IDs."""
    grouped: dict[int, int] = {}
    for row in items:
        if not isinstance(row, Mapping):
            raise ValueError("Each cart row must be a mapping")
        product_id = row.get("product_id")
        quantity = row.get("quantity")
        if type(product_id) is not int or product_id <= 0:
            raise ValueError("product_id must be a positive integer")
        if type(quantity) is not int or quantity <= 0:
            raise ValueError("quantity must be a positive integer")
        grouped[product_id] = grouped.get(product_id, 0) + quantity
    if not grouped:
        raise ValueError("The cart must contain at least one product")
    return grouped


def _stock_values(product: Mapping[str, Any]) -> tuple[int, int]:
    """Validate inventory fields and return (physical stock, reserved stock)."""
    stock_qty = product.get("stock_qty")
    reserved_qty = product.get("reserved_qty", 0)
    if type(stock_qty) is not int or type(reserved_qty) is not int:
        raise ValueError("stock_qty and reserved_qty must be integers")
    if stock_qty < 0 or reserved_qty < 0 or reserved_qty > stock_qty:
        raise ValueError("Inventory invariant failed: 0 <= reserved_qty <= stock_qty")
    return stock_qty, reserved_qty


def search_products(
    products: Mapping[int, dict[str, Any]],
    franchises: Mapping[int, Mapping[str, Any]],
    query: str = "",
    category_id: int | None = None,
    franchise_id: int | None = None,
    available_only: bool = False,
) -> list[dict[str, Any]]:
    """Find active products by name/franchise and optional filters.

    Search examines each product once. The returned list contains product
    records in their input order; it does not sort or mutate the catalog.
    """
    if not isinstance(query, str):
        raise ValueError("query must be text")
    if category_id is not None and (type(category_id) is not int or category_id <= 0):
        raise ValueError("category_id must be a positive integer or None")
    if franchise_id is not None and (type(franchise_id) is not int or franchise_id <= 0):
        raise ValueError("franchise_id must be a positive integer or None")
    if type(available_only) is not bool:
        raise ValueError("available_only must be Boolean")

    needle = query.strip().casefold()
    result: list[dict[str, Any]] = []
    for product in products.values():
        if not product.get("active", True):
            continue
        if category_id is not None and product.get("category_id") != category_id:
            continue
        product_franchise_id = product.get("franchise_id")
        if franchise_id is not None and product_franchise_id != franchise_id:
            continue
        if available_only:
            stock_qty, reserved_qty = _stock_values(product)
            if stock_qty - reserved_qty <= 0:
                continue

        name = str(product.get("name", "")).casefold()
        franchise = {}
        if product_franchise_id is not None:
            franchise = franchises.get(product_franchise_id, {})
        franchise_name = str(franchise.get("name", "")).casefold()
        if needle and needle not in name and needle not in franchise_name:
            continue
        result.append(product)
    return result


def create_order(
    customer_id: int,
    cart: Iterable[Mapping[str, Any]],
    products: dict[int, dict[str, Any]],
    order_id: int,
    delivery_method: str,
    delivery_cost: Any = Decimal("0.00"),
) -> dict[str, Any]:
    """Validate the entire cart, reserve stock, and create an unpaid order.

    No inventory is changed until every row, price, and availability check has
    passed. This gives the in-memory demonstration all-or-nothing behavior for
    a single process; a database implementation must use a transaction.
    """
    if type(customer_id) is not int or customer_id <= 0:
        raise ValueError("customer_id must be a positive integer")
    if type(order_id) is not int or order_id <= 0:
        raise ValueError("order_id must be a positive integer")
    if not isinstance(delivery_method, str) or not delivery_method.strip():
        raise ValueError("delivery_method is required")

    grouped = _group_cart_items(cart)
    delivery_amount = _money(delivery_cost, "delivery_cost")
    prepared_items: list[dict[str, Any]] = []
    goods_total = Decimal("0.00")

    for product_id, quantity in grouped.items():
        product = products.get(product_id)
        if product is None or not product.get("active", True):
            raise ValueError(f"Product {product_id} is missing or inactive")
        stock_qty, reserved_qty = _stock_values(product)
        if stock_qty - reserved_qty < quantity:
            raise ValueError(f"Insufficient available stock for product {product_id}")
        unit_price = _money(product.get("unit_price"), f"unit_price[{product_id}]")
        prepared_items.append({
            "product_id": product_id,
            "quantity": quantity,
            "unit_price": unit_price,
        })
        goods_total += unit_price * quantity

    total = (goods_total + delivery_amount).quantize(CENT)

    # All checks are complete. Reserve the stock and create the order.
    for line in prepared_items:
        product = products[line["product_id"]]
        product["reserved_qty"] = product.get("reserved_qty", 0) + line["quantity"]

    return {
        "order_id": order_id,
        "customer_id": customer_id,
        "status": "awaiting_payment",
        "delivery_method": delivery_method.strip(),
        "delivery_cost": delivery_amount,
        "total": total,
        "items": prepared_items,
    }


def process_payment(
    order: dict[str, Any],
    products: dict[int, dict[str, Any]],
    payment_accepted: bool,
) -> dict[str, Any]:
    """Finalize a successful payment or release reservations after failure."""
    if type(payment_accepted) is not bool:
        raise ValueError("payment_accepted must be Boolean")
    if order.get("status") != "awaiting_payment":
        raise ValueError("Only an order awaiting payment can be processed")

    # Validate all lines before changing any product, preventing partial updates.
    checked: list[tuple[dict[str, Any], int]] = []
    for line in order.get("items", []):
        product_id = line.get("product_id")
        quantity = line.get("quantity")
        if type(product_id) is not int or type(quantity) is not int or quantity <= 0:
            raise ValueError("Order contains an invalid item")
        product = products.get(product_id)
        if product is None:
            raise ValueError(f"Product {product_id} no longer exists")
        stock_qty, reserved_qty = _stock_values(product)
        if reserved_qty < quantity:
            raise ValueError(f"Reservation for product {product_id} is inconsistent")
        if payment_accepted and stock_qty < quantity:
            raise ValueError(f"Physical stock for product {product_id} is inconsistent")
        checked.append((product, quantity))
    if not checked:
        raise ValueError("Order contains no items")

    for product, quantity in checked:
        product["reserved_qty"] -= quantity
        if payment_accepted:
            product["stock_qty"] -= quantity

    order["status"] = "paid" if payment_accepted else "cancelled"
    order["payment_status"] = "accepted" if payment_accepted else "failed"
    return order


def _sample_data() -> tuple[dict[int, dict[str, Any]], dict[int, dict[str, Any]]]:
    """Return a small demonstration catalog; the entries are not market data."""
    products = {
        1001: {
            "product_id": 1001,
            "name": "Фигурка Наруто",
            "category_id": 1,
            "franchise_id": 1,
            "unit_price": Decimal("3490.00"),
            "stock_qty": 3,
            "reserved_qty": 0,
            "active": True,
        },
        1002: {
            "product_id": 1002,
            "name": "Манга Наруто, том 1",
            "category_id": 2,
            "franchise_id": 1,
            "unit_price": Decimal("690.00"),
            "stock_qty": 8,
            "reserved_qty": 0,
            "active": True,
        },
        1003: {
            "product_id": 1003,
            "name": "Брелок Годжо",
            "category_id": 3,
            "franchise_id": 2,
            "unit_price": Decimal("490.00"),
            "stock_qty": 2,
            "reserved_qty": 0,
            "active": True,
        },
    }
    franchises = {
        1: {"franchise_id": 1, "name": "Наруто"},
        2: {"franchise_id": 2, "name": "Магическая битва"},
    }
    return products, franchises


def main() -> None:
    products, franchises = _sample_data()
    found = search_products(products, franchises, query="наруто", available_only=True)
    print(f"Найдено товаров по запросу «Наруто»: {len(found)}")

    order = create_order(
        customer_id=501,
        cart=[
            {"product_id": 1001, "quantity": 1},
            {"product_id": 1002, "quantity": 2},
        ],
        products=products,
        order_id=1,
        delivery_method="Курьер",
        delivery_cost=Decimal("450.00"),
    )
    print(f"Заказ №{order['order_id']}: {order['total']:.2f} руб.; статус {order['status']}")

    process_payment(order, products, payment_accepted=True)
    print(
        f"После оплаты: статус {order['status']}; "
        f"доступно фигурок Наруто: "
        f"{products[1001]['stock_qty'] - products[1001]['reserved_qty']}"
    )


if __name__ == "__main__":
    main()
