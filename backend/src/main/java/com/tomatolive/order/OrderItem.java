package com.tomatolive.order;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;

@Entity
@Table(name = "order_items")
public class OrderItem {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "order_id", nullable = false, length = 36)
    private String orderId;

    @Column(name = "menu_item_id", length = 36)
    private String menuItemId;

    @Column(nullable = false, length = 200)
    private String name;

    @Column(nullable = false)
    private int quantity;

    @Column(name = "unit_price", nullable = false, precision = 10, scale = 2)
    private BigDecimal unitPrice;

    public OrderItem() {}

    public static OrderItem create(String orderId, String menuItemId, String name, int quantity, BigDecimal unitPrice) {
        OrderItem item = new OrderItem();
        item.id = UUID.randomUUID().toString();
        item.orderId = orderId;
        item.menuItemId = menuItemId;
        item.name = name;
        item.quantity = quantity;
        item.unitPrice = unitPrice.setScale(2, RoundingMode.HALF_UP);
        return item;
    }

    public String getId() { return id; }
    public String getOrderId() { return orderId; }
    public String getMenuItemId() { return menuItemId; }
    public String getName() { return name; }
    public int getQuantity() { return quantity; }
    public BigDecimal getUnitPrice() { return unitPrice; }
}
