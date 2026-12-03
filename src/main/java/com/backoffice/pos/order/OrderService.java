package com.backoffice.pos.order;

import com.backoffice.pos.catalog.Product;
import com.backoffice.pos.catalog.ProductRepository;
import com.backoffice.pos.catalog.ProductVariant;
import com.backoffice.pos.catalog.ProductVariantRepository;
import com.backoffice.pos.common.exception.ApiException;
import com.backoffice.pos.common.exception.NotFoundException;
import com.backoffice.pos.common.web.PageResponse;
import com.backoffice.pos.floor.RestaurantTable;
import com.backoffice.pos.floor.TableRepository;
import com.backoffice.pos.inventory.StockService;
import com.backoffice.pos.inventory.StockUnit;
import com.backoffice.pos.order.dto.OrderDtos.OrderSummary;
import com.backoffice.pos.order.dto.OrderRequest;
import com.backoffice.pos.order.dto.OrderResponse;
import com.backoffice.pos.order.dto.ServiceBillRequest;
import com.backoffice.pos.security.CurrentUser;
import com.backoffice.pos.store.StoreResolver;
import com.backoffice.pos.tenancy.TenantContext;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
public class OrderService {

    private static final long ORDER_NUMBER_BASE = 1000L;
    private static final java.util.Random RANDOM = new java.util.Random();

    private final OrderRepository orders;
    private final ProductRepository products;
    private final ProductVariantRepository variants;
    private final TableRepository tables;
    private final PaymentDeviceRepository devices;
    private final StoreResolver storeResolver;
    private final StockService stockService;
    private final OrderItemUnitRepository orderItemUnits;
    private final com.backoffice.pos.inventory.StockUnitRepository stockUnits;
    private final com.backoffice.pos.customer.CustomerService customerService;

    public OrderService(OrderRepository orders, ProductRepository products, ProductVariantRepository variants,
                        TableRepository tables, PaymentDeviceRepository devices, StoreResolver storeResolver,
                        StockService stockService, OrderItemUnitRepository orderItemUnits,
                        com.backoffice.pos.inventory.StockUnitRepository stockUnits,
                        com.backoffice.pos.customer.CustomerService customerService) {
        this.orders = orders;
        this.products = products;
        this.variants = variants;
        this.tables = tables;
        this.devices = devices;
        this.storeResolver = storeResolver;
        this.stockService = stockService;
        this.orderItemUnits = orderItemUnits;
        this.stockUnits = stockUnits;
        this.customerService = customerService;
    }

    /** A pending stock drawdown recorded while building items, applied after the order is saved. */
    private record Draw(ProductVariant variant, OrderItem item, int quantity, List<Long> unitIds) {
    }

    @Transactional(readOnly = true)
    public PageResponse<OrderSummary> list(OrderStatus status, Pageable pageable) {
        Long storeId = storeResolver.currentStoreId();
        Page<Order> page = status != null
                ? orders.findByStoreIdAndStatus(storeId, status, pageable)
                : orders.findByStoreId(storeId, pageable);
        return PageResponse.of(page, OrderSummary::from);
    }

    @Transactional(readOnly = true)
    public OrderResponse get(Long id) {
        Order o = load(id);
        return OrderResponse.from(o, serialsByItem(o), unitIdsByItem(o));
    }

    @Transactional
    public OrderResponse create(OrderRequest req) {
        return place(req, null, null);
    }

    /**
     * Exchange / return: supersede an existing order and create a new one that
     * keeps the same receipt barcode. The original's stock is restored and its
     * customer-account charge reversed (its items/totals are left intact — only
     * its status flips to EXCHANGED), then the edited cart is placed as a brand
     * new order linked back to it. Difference is collected or refunded via the
     * new order's payment.
     */
    @Transactional
    public OrderResponse exchange(Long originalOrderId, OrderRequest req) {
        Order original = load(originalOrderId);
        if (original.getStatus() == OrderStatus.EXCHANGED) {
            throw new ApiException(HttpStatus.CONFLICT,
                    "This receipt was already exchanged — scan the latest receipt for this sale.");
        }
        if (original.getStatus() == OrderStatus.VOID || original.getStatus() == OrderStatus.CANCELLED) {
            throw new ApiException(HttpStatus.CONFLICT, "A voided or cancelled order cannot be exchanged.");
        }
        // Undo the original so the new order can be placed from a clean slate:
        // restore its stock (serialized units become available again) and reverse
        // its account charge, then mark it superseded.
        restoreStock(original);
        BigDecimal origReceived = original.getPayments().stream()
                .map(Payment::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        customerService.reverseOrderCharge(original.getCustomerId(), original.getId(),
                original.getOrderNumber(), original.getTotal(), origReceived);
        original.setStatus(OrderStatus.EXCHANGED);
        orders.save(original);
        return place(req, original, origReceived);
    }

    /** Place an order. When {@code original} is non-null this is an exchange: the
     *  new order inherits the original's receipt code and records the lineage.
     *  {@code prevPaid} is what the customer already paid on the superseded order. */
    private OrderResponse place(OrderRequest req, Order original, BigDecimal prevPaid) {
        Long businessId = TenantContext.requireBusinessId();
        Long storeId = storeResolver.currentStoreId();

        Order order = new Order();
        order.setBusinessId(businessId);
        order.setStoreId(storeId);
        order.setOrderNumber(nextOrderNumber(businessId));
        if (original != null) {
            order.setReceiptCode(original.getReceiptCode());
            order.setExchangedFromOrderId(original.getId());
            order.setOriginalOrderNumber(original.getOriginalOrderNumber() != null
                    ? original.getOriginalOrderNumber() : original.getOrderNumber());
            order.setExchangePrevPaid(nvl(prevPaid));
        } else {
            order.setReceiptCode(generateReceiptCode(businessId));
            order.setOriginalOrderNumber(order.getOrderNumber());
        }
        order.setType(req.type());
        order.setStatus(OrderStatus.CONFIRMED);
        order.setGuestCount(req.guestCount() == null || req.guestCount() < 1 ? 1 : req.guestCount());
        order.setKitchenNote(req.kitchenNote());
        order.setHandlerName(safeHandlerName());

        // A table is attached whenever one is supplied (dine-in verticals only);
        // customer details are stored whenever supplied (delivery/repair/service).
        // The store's vertical decides which the POS collects — the backend just
        // records what it is given.
        if (req.tableId() != null) {
            RestaurantTable table = tables.findByIdAndStoreId(req.tableId(), storeId)
                    .orElseThrow(() -> NotFoundException.of("Table", req.tableId()));
            order.setTableId(table.getId());
            order.setTableName(table.getName());
        }
        order.setCustomerId(req.customerId());
        if (StringUtils.hasText(req.customerName()) || StringUtils.hasText(req.customerAddress())
                || StringUtils.hasText(req.customerPhone())) {
            order.setCustomerName(req.customerName());
            order.setCustomerPhone(req.customerPhone());
            order.setCustomerAddress(req.customerAddress());
        }

        List<Draw> draws = buildItems(order, req, storeId);
        applyTotals(order, req);
        // Payment records what was actually received. For a walk-in it can't exceed
        // the total; for an attached customer it may (the extra clears their
        // previous dues). The account balance tracks the rest.
        BigDecimal received = req.customerId() != null
                ? receivedUncapped(req.amountReceived(), order.getTotal())
                : cap(req.amountReceived(), order.getTotal());
        if (req.payment() != null) {
            Payment pay = buildPayment(req.payment().method(), req.payment().deviceId(), received, storeId);
            if (pay != null) {
                order.addPayment(pay);
            }
        }

        // Persist the order first so its id (and each item's id) can link the SALE
        // ledger rows and the sold serial snapshots, then draw down stock.
        // Insufficient stock / unavailable serials throw and roll the whole tx back.
        Order saved = orders.save(order);
        Map<Long, List<String>> serialsByItem = new java.util.HashMap<>();
        for (Draw d : draws) {
            List<StockUnit> soldUnits = stockService.sell(
                    d.variant(), d.quantity(), d.unitIds(), saved.getId(), d.item().getId());
            if (!soldUnits.isEmpty()) {
                List<String> serials = new ArrayList<>();
                for (StockUnit u : soldUnits) {
                    // Snapshot the unit's identity: its IMEI/serial if present, else its
                    // barcode (always set now), else a last-resort id. The column is NOT NULL.
                    String snapshot = u.getSerial();
                    if (snapshot == null || snapshot.isBlank()) {
                        snapshot = u.getBarcode();
                    }
                    if (snapshot == null || snapshot.isBlank()) {
                        snapshot = "UNIT-" + u.getId();
                    }
                    OrderItemUnit oiu = new OrderItemUnit();
                    oiu.setOrderItemId(d.item().getId());
                    oiu.setStockUnitId(u.getId());
                    oiu.setSerial(snapshot);
                    orderItemUnits.save(oiu);
                    serials.add(snapshot);
                }
                serialsByItem.put(d.item().getId(), serials);
            }
        }
        // Record the sale on the customer's running account; snapshot the new balance.
        BigDecimal newBalance = customerService.applyOrderCharge(
                req.customerId(), saved.getId(), saved.getOrderNumber(), saved.getTotal(), received);
        if (newBalance != null) {
            saved.setCustomerBalanceAfter(newBalance);
            saved = orders.save(saved);
        }
        return OrderResponse.from(saved, serialsByItem, unitIdsByItem(saved));
    }

    /** Find the active order in a receipt chain by its scanned barcode. */
    @Transactional(readOnly = true)
    public OrderResponse lookupByReceipt(String code) {
        if (!StringUtils.hasText(code)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "No receipt code supplied");
        }
        Long storeId = storeResolver.currentStoreId();
        Order o = orders.findTopByStoreIdAndReceiptCodeAndStatusNotOrderByOrderNumberDesc(
                        storeId, code.trim(), OrderStatus.EXCHANGED)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
                        "No receipt matches that barcode in this store."));
        return OrderResponse.from(o, serialsByItem(o), unitIdsByItem(o));
    }

    private String generateReceiptCode(Long businessId) {
        for (int i = 0; i < 25; i++) {
            StringBuilder sb = new StringBuilder();
            sb.append(1 + RANDOM.nextInt(9)); // first digit 1-9 (12 digits total)
            for (int d = 0; d < 11; d++) {
                sb.append(RANDOM.nextInt(10));
            }
            String code = sb.toString();
            if (!orders.existsByBusinessIdAndReceiptCode(businessId, code)) {
                return code;
            }
        }
        throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Could not generate a unique receipt code");
    }

    /**
     * Create a POS order that bills a service/repair job: a line for the service's
     * base charge plus a line per part consumed. Stock is NOT drawn here — parts
     * were already consumed when they were added to the job. Returns the order so
     * the POS can print its receipt.
     */
    @Transactional
    public OrderResponse createServiceBill(ServiceBillRequest bill) {
        Long businessId = TenantContext.requireBusinessId();
        Long storeId = storeResolver.currentStoreId();

        Order order = new Order();
        order.setBusinessId(businessId);
        order.setStoreId(storeId);
        order.setOrderNumber(nextOrderNumber(businessId));
        order.setType(OrderType.SERVICE);
        order.setStatus(OrderStatus.CONFIRMED);
        order.setGuestCount(1);
        order.setHandlerName(safeHandlerName());
        order.setCustomerId(bill.customerId());
        if (StringUtils.hasText(bill.customerName()) || StringUtils.hasText(bill.customerPhone())) {
            order.setCustomerName(bill.customerName());
            order.setCustomerPhone(bill.customerPhone());
        }

        int sort = 0;
        BigDecimal charge = nvl(bill.serviceCharge());
        OrderItem serviceLine = new OrderItem();
        serviceLine.setProductName(StringUtils.hasText(bill.serviceName()) ? bill.serviceName() : "Service");
        serviceLine.setQuantity(1);
        serviceLine.setUnitPrice(charge);
        serviceLine.setOriginalUnitPrice(charge);
        serviceLine.setTaxAmount(BigDecimal.ZERO);
        serviceLine.setLineTotal(charge);
        serviceLine.setSortOrder(sort++);
        order.addItem(serviceLine);

        if (bill.lines() != null) {
            for (ServiceBillRequest.BillLine line : bill.lines()) {
                if (line == null) {
                    continue;
                }
                int qty = line.quantity() < 1 ? 1 : line.quantity();
                BigDecimal unit = nvl(line.unitPrice());
                OrderItem item = new OrderItem();
                item.setProductId(line.productId());
                item.setProductName(line.productName());
                item.setVariantId(line.variantId());
                item.setVariantName(line.variantName());
                item.setQuantity(qty);
                item.setUnitPrice(unit);
                item.setOriginalUnitPrice(unit);
                item.setTaxAmount(BigDecimal.ZERO);
                item.setLineTotal(unit.multiply(BigDecimal.valueOf(qty)));
                item.setSortOrder(sort++);
                order.addItem(item);
            }
        }

        BigDecimal subtotal = order.getItems().stream()
                .map(OrderItem::getLineTotal).reduce(BigDecimal.ZERO, BigDecimal::add);
        order.setSubtotal(subtotal);
        order.setTaxTotal(BigDecimal.ZERO);
        order.setDiscountTotal(BigDecimal.ZERO);
        order.setTotal(subtotal);

        BigDecimal received = bill.customerId() != null
                ? receivedUncapped(bill.amountReceived(), subtotal)
                : cap(bill.amountReceived(), subtotal);
        Payment payment = buildPayment(bill.paymentMethod(), bill.deviceId(), received, storeId);
        if (payment != null) {
            order.addPayment(payment);
        }

        Order saved = orders.save(order);
        BigDecimal newBalance = customerService.applyOrderCharge(
                bill.customerId(), saved.getId(), saved.getOrderNumber(), subtotal, received);
        if (newBalance != null) {
            saved.setCustomerBalanceAfter(newBalance);
            saved = orders.save(saved);
        }
        return OrderResponse.from(saved);
    }

    @Transactional
    public OrderResponse updateStatus(Long id, OrderStatus status) {
        Order order = load(id);
        order.setStatus(status);
        Order saved = orders.save(order);
        return OrderResponse.from(saved, serialsByItem(saved));
    }

    @Transactional
    public OrderResponse voidOrder(Long id) {
        Order order = load(id);
        if (order.getStatus() == OrderStatus.COMPLETED) {
            throw new ApiException(HttpStatus.CONFLICT, "A completed order cannot be voided");
        }
        // Return the sold stock to inventory (only on the first void).
        if (order.getStatus() != OrderStatus.VOID) {
            restoreStock(order);
            order.setStatus(OrderStatus.VOID);
        }
        Order saved = orders.save(order);
        return OrderResponse.from(saved, serialsByItem(saved));
    }

    /** Puts an order's items back into stock (on void) via the ledger. */
    private void restoreStock(Order order) {
        for (OrderItem item : order.getItems()) {
            if (item.getVariantId() == null) {
                continue;
            }
            variants.findByIdAndStoreId(item.getVariantId(), order.getStoreId())
                    .filter(ProductVariant::isInventoryTracked) // non-tracked items never drew stock
                    .ifPresent(v -> stockService.restore(v, item.getQuantity(), order.getId(), item.getId()));
        }
    }

    // ---- helpers ----

    private Order load(Long id) {
        return orders.findByIdAndStoreId(id, storeResolver.currentStoreId())
                .orElseThrow(() -> NotFoundException.of("Order", id));
    }

    /** The serial numbers sold on each order line, keyed by order-item id. */
    private Map<Long, List<String>> serialsByItem(Order order) {
        List<Long> itemIds = order.getItems().stream().map(OrderItem::getId).filter(java.util.Objects::nonNull).toList();
        if (itemIds.isEmpty()) {
            return Map.of();
        }
        return orderItemUnits.findByOrderItemIdIn(itemIds).stream()
                .collect(Collectors.groupingBy(
                        OrderItemUnit::getOrderItemId,
                        Collectors.mapping(OrderItemUnit::getSerial, Collectors.toList())));
    }

    /** The stock-unit ids sold on each order line (so an exchange can re-sell the
     *  same pieces), keyed by order-item id. */
    private Map<Long, List<Long>> unitIdsByItem(Order order) {
        List<Long> itemIds = order.getItems().stream().map(OrderItem::getId).filter(java.util.Objects::nonNull).toList();
        if (itemIds.isEmpty()) {
            return Map.of();
        }
        return orderItemUnits.findByOrderItemIdIn(itemIds).stream()
                .filter(u -> u.getStockUnitId() != null)
                .collect(Collectors.groupingBy(
                        OrderItemUnit::getOrderItemId,
                        Collectors.mapping(OrderItemUnit::getStockUnitId, Collectors.toList())));
    }

    private long nextOrderNumber(Long businessId) {
        return orders.findTopByBusinessIdOrderByOrderNumberDesc(businessId)
                .map(o -> o.getOrderNumber() + 1)
                .orElse(ORDER_NUMBER_BASE + 1);
    }

    private List<Draw> buildItems(Order order, OrderRequest req, Long storeId) {
        List<Draw> draws = new ArrayList<>();
        int sort = 0;
        for (OrderRequest.Line line : req.items()) {
            if (line == null) {
                continue;
            }
            ProductVariant variant = resolveVariant(line, storeId);
            // For a serialized (scanned/picked) line, the UNIT is authoritative: resolve
            // the variant from the unit itself so a slightly-off client variantId can't
            // cause a "unit no longer available" mismatch. All units must share a variant.
            List<Long> unitIds = line.unitIds() == null ? List.of()
                    : line.unitIds().stream().filter(java.util.Objects::nonNull).toList();
            if (!unitIds.isEmpty()) {
                com.backoffice.pos.inventory.StockUnit firstUnit = stockUnits.findById(unitIds.get(0))
                        .filter(u -> storeId.equals(u.getStoreId()))
                        .orElseThrow(() -> new ApiException(HttpStatus.CONFLICT,
                                "The scanned item is not in this store's stock"));
                variant = variants.findByIdAndStoreId(firstUnit.getVariantId(), storeId)
                        .orElseThrow(() -> NotFoundException.of("Variant", firstUnit.getVariantId()));
            }
            Product product = variant.getProduct();
            int qty = line.quantity() == null || line.quantity() < 1 ? 1 : line.quantity();

            // A serialized line sells specific units; its quantity is the number of
            // serials chosen, so the cart's quantity is ignored in favour of that.
            if (variant.isSerialized()) {
                if (unitIds == null || unitIds.isEmpty()) {
                    throw new ApiException(HttpStatus.BAD_REQUEST,
                            "Select the unit(s) to sell for \"" + product.getName() + "\"");
                }
                qty = unitIds.size();
            }

            OrderItem item = new OrderItem();
            item.setProductId(product != null ? product.getId() : null);
            item.setProductName(product != null ? product.getName() : variant.getVariantName());
            item.setVariantId(variant.getId());
            item.setVariantName(variant.getVariantName());
            item.setSeatNumber(line.seatNumber());
            item.setQuantity(qty);
            item.setSpecialInstructions(line.specialInstructions());
            item.setSortOrder(sort++);

            // Honor a manual per-line price override when supplied; otherwise use
            // the variant's current catalog price. The catalog price is unchanged.
            BigDecimal catalogPrice = nvl(variant.getPrice());
            BigDecimal grossPrice = (line.unitPrice() != null && line.unitPrice().compareTo(BigDecimal.ZERO) >= 0)
                    ? line.unitPrice()
                    : catalogPrice;
            // Tax is a per-variant percentage. For an INCLUSIVE variant the price
            // already contains the tax, so the line's net price = price / (1+rate)
            // and the tax is the remainder. For EXCLUSIVE the net = price and the
            // tax is added on top (reflected in the order total).
            BigDecimal rate = nvl(variant.getTaxRate());
            BigDecimal netUnit = taxableNet(grossPrice, rate, variant.isTaxInclusive());
            BigDecimal taxUnit = variant.isTaxInclusive()
                    ? grossPrice.subtract(netUnit)
                    : netUnit.multiply(rate).divide(HUNDRED, 2, RoundingMode.HALF_UP);
            BigDecimal origNet = taxableNet(catalogPrice, rate, variant.isTaxInclusive());
            BigDecimal q = BigDecimal.valueOf(qty);
            item.setUnitPrice(netUnit);
            item.setOriginalUnitPrice(origNet);
            item.setTaxAmount(taxUnit.multiply(q));
            item.setLineTotal(netUnit.multiply(q));
            order.addItem(item);
            // Only draw stock for inventory-tracked variants; a non-tracked item
            // sells freely with no on-hand check or deduction.
            if (variant.isInventoryTracked()) {
                draws.add(new Draw(variant, item, qty, unitIds));
            }
        }
        if (order.getItems().isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "An order must contain at least one item");
        }
        return draws;
    }

    /** Resolves the sold variant for a line: by variantId, else the product's default variant. */
    private ProductVariant resolveVariant(OrderRequest.Line line, Long storeId) {
        if (line.variantId() != null) {
            return variants.findByIdAndStoreId(line.variantId(), storeId)
                    .orElseThrow(() -> NotFoundException.of("Variant", line.variantId()));
        }
        if (line.productId() != null) {
            Product p = products.findByIdAndStoreId(line.productId(), storeId)
                    .orElseThrow(() -> NotFoundException.of("Product", line.productId()));
            ProductVariant dv = p.defaultVariant();
            if (dv == null) {
                throw new ApiException(HttpStatus.CONFLICT, "Product \"" + p.getName() + "\" has no variant to sell");
            }
            return dv;
        }
        throw new ApiException(HttpStatus.BAD_REQUEST, "Each order line needs a product or variant");
    }

    private void applyTotals(Order order, OrderRequest req) {
        BigDecimal subtotal = order.getItems().stream()
                .map(OrderItem::getLineTotal)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal taxTotal = order.getItems().stream()
                .map(OrderItem::getTaxAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        BigDecimal discountTotal = BigDecimal.ZERO;
        if (req.discountType() != null && req.discountValue() != null
                && req.discountValue().compareTo(BigDecimal.ZERO) > 0) {
            order.setDiscountType(req.discountType());
            order.setDiscountValue(req.discountValue());
            discountTotal = req.discountType() == DiscountType.PERCENTAGE
                    ? subtotal.multiply(req.discountValue()).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP)
                    : req.discountValue();
            // Never discount below zero.
            if (discountTotal.compareTo(subtotal) > 0) {
                discountTotal = subtotal;
            }
        }

        order.setSubtotal(subtotal);
        order.setTaxTotal(taxTotal);
        order.setDiscountTotal(discountTotal);
        order.setTotal(subtotal.add(taxTotal).subtract(discountTotal));
    }

    /** Amount actually received: defaults to the full total, never negative, never above the total. */
    private static BigDecimal cap(BigDecimal received, BigDecimal total) {
        BigDecimal t = nvl(total);
        if (received == null) {
            return t;
        }
        BigDecimal r = received.compareTo(BigDecimal.ZERO) < 0 ? BigDecimal.ZERO : received;
        return r.compareTo(t) > 0 ? t : r;
    }

    /** Amount received for an account customer: defaults to the total, never negative,
     *  but NOT capped (the extra pays down their previous balance). */
    private static BigDecimal receivedUncapped(BigDecimal received, BigDecimal total) {
        if (received == null) {
            return nvl(total);
        }
        return received.compareTo(BigDecimal.ZERO) < 0 ? BigDecimal.ZERO : received;
    }

    /** Build a Payment for a given method/device/amount, or null when no method is given. */
    private Payment buildPayment(PaymentMethod method, Long deviceId, BigDecimal amount, Long storeId) {
        if (method == null) {
            return null;
        }
        Payment payment = new Payment();
        payment.setMethod(method);
        payment.setAmount(amount);
        payment.setStatus(method == PaymentMethod.COD ? PaymentStatus.PENDING : PaymentStatus.SUCCESSFUL);
        if (method == PaymentMethod.CARD && deviceId != null) {
            PaymentDevice device = devices.findByIdAndStoreId(deviceId, storeId)
                    .orElseThrow(() -> NotFoundException.of("Payment device", deviceId));
            payment.setDeviceId(device.getId());
            payment.setDeviceSerial(device.getSerialNumber());
        }
        return payment;
    }

    private String safeHandlerName() {
        try {
            return CurrentUser.get().displayName();
        } catch (Exception e) {
            return null;
        }
    }

    private static BigDecimal nvl(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    /** The net (pre-tax) unit price: price / (1 + rate%) for an inclusive variant, else the price itself. */
    private static BigDecimal taxableNet(BigDecimal gross, BigDecimal rate, boolean inclusive) {
        BigDecimal g = nvl(gross);
        BigDecimal r = nvl(rate);
        if (!inclusive || r.signum() <= 0) {
            return g;
        }
        return g.multiply(HUNDRED).divide(HUNDRED.add(r), 2, RoundingMode.HALF_UP);
    }
}
