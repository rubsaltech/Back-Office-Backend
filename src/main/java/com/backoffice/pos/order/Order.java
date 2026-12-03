package com.backoffice.pos.order;

import com.backoffice.pos.common.TenantEntity;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * A cashier order. Totals are computed and snapshotted server-side; items and
 * payments are children of the aggregate. {@code orderNumber} is a per-business
 * running number shown to the user.
 */
@Entity
@Table(
        name = "orders",
        uniqueConstraints = @UniqueConstraint(columnNames = {"business_id", "order_number"})
)
@Getter
@Setter
public class Order extends TenantEntity {

    @Column(name = "store_id")
    private Long storeId;

    @Column(name = "order_number", nullable = false)
    private Long orderNumber;

    /** Scannable barcode printed on the receipt. Shared across an exchange chain:
     *  an exchange's new order keeps the original's code so the paper still scans. */
    @Column(name = "receipt_code", nullable = false, length = 20)
    private String receiptCode;

    /** The order this one replaced via an exchange/return (null for an original). */
    @Column(name = "exchanged_from_order_id")
    private Long exchangedFromOrderId;

    /** The first order number in this receipt's chain (equals orderNumber for an
     *  original). Printed as "Edited order of #X" on an exchange receipt. */
    @Column(name = "original_order_number")
    private Long originalOrderNumber;

    /** Amount already paid on the order this one replaced (exchange only). The
     *  receipt shows the refund due / extra to collect = exchangePrevPaid − total. */
    @Column(name = "exchange_prev_paid", precision = 12, scale = 2)
    private BigDecimal exchangePrevPaid;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private OrderType type;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private OrderStatus status = OrderStatus.CONFIRMED;

    @Column(name = "table_id")
    private Long tableId;

    @Column(name = "table_name")
    private String tableName;

    @Column(name = "guest_count", nullable = false)
    private int guestCount = 1;

    /** Optional POS customer this order is attached to (null for a walk-in). */
    @Column(name = "customer_id")
    private Long customerId;

    /** The customer's account balance right after this order (null for a walk-in).
     *  Positive = the customer owes; negative = they are in advance/credit. */
    @Column(name = "customer_balance_after", precision = 12, scale = 2)
    private BigDecimal customerBalanceAfter;

    @Column(name = "customer_name")
    private String customerName;

    @Column(name = "customer_phone")
    private String customerPhone;

    @Column(name = "customer_address")
    private String customerAddress;

    @Column(name = "handler_name")
    private String handlerName;

    @Column(name = "kitchen_note", length = 1000)
    private String kitchenNote;

    @Enumerated(EnumType.STRING)
    @Column(name = "discount_type", length = 20)
    private DiscountType discountType;

    @Column(name = "discount_value", nullable = false, precision = 12, scale = 2)
    private BigDecimal discountValue = BigDecimal.ZERO;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal subtotal = BigDecimal.ZERO;

    @Column(name = "tax_total", nullable = false, precision = 12, scale = 2)
    private BigDecimal taxTotal = BigDecimal.ZERO;

    @Column(name = "discount_total", nullable = false, precision = 12, scale = 2)
    private BigDecimal discountTotal = BigDecimal.ZERO;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal total = BigDecimal.ZERO;

    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("sortOrder ASC")
    private List<OrderItem> items = new ArrayList<>();

    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<Payment> payments = new ArrayList<>();

    public void addItem(OrderItem item) {
        item.setOrder(this);
        items.add(item);
    }

    public void addPayment(Payment payment) {
        payment.setOrder(this);
        payments.add(payment);
    }
}
