package com.backoffice.pos.reporting;

import com.backoffice.pos.catalog.CatalogStatus;
import com.backoffice.pos.catalog.ProductRepository;
import com.backoffice.pos.catalog.ProductVariant;
import com.backoffice.pos.catalog.ProductVariantRepository;
import com.backoffice.pos.order.OrderRepository;
import com.backoffice.pos.order.OrderStatus;
import com.backoffice.pos.reporting.DashboardSummary.EmployeeOverview;
import com.backoffice.pos.reporting.DashboardSummary.TopProduct;
import com.backoffice.pos.reporting.DashboardSummary.TrendPoint;
import com.backoffice.pos.staff.EmployeeRepository;
import com.backoffice.pos.store.StoreResolver;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

@Service
public class DashboardService {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE");

    private final ProductRepository products;
    private final ProductVariantRepository variants;
    private final EmployeeRepository employees;
    private final OrderRepository orders;
    private final StoreResolver storeResolver;

    public DashboardService(ProductRepository products, ProductVariantRepository variants,
                            EmployeeRepository employees, OrderRepository orders,
                            StoreResolver storeResolver) {
        this.products = products;
        this.variants = variants;
        this.employees = employees;
        this.orders = orders;
        this.storeResolver = storeResolver;
    }

    @Transactional(readOnly = true)
    public DashboardSummary summary() {
        Long storeId = storeResolver.currentStoreId();
        // Statuses that don't count toward revenue/order totals: voided sales and
        // the superseded side of an exchange (its replacement carries the revenue).
        List<OrderStatus> excluded = List.of(OrderStatus.VOID, OrderStatus.EXCHANGED);
        ZoneId zone = ZoneId.systemDefault();
        LocalDate today = LocalDate.now(zone);

        List<TopProduct> top = variants.findTopSellingByStore(storeId, PageRequest.of(0, 7)).stream()
                .map(v -> new TopProduct(topName(v), v.getQuantitySold()))
                .toList();

        List<EmployeeOverview> overview = employees.findTop6ByStores_IdOrderBySalesTotalDesc(storeId).stream()
                .map(e -> new EmployeeOverview(String.valueOf(e.getId()), e.getFullName(), e.getEmail(),
                        e.getSalesTotal(), e.getTipsTotal()))
                .toList();

        // Sales for each of the last 7 days (oldest → today).
        List<TrendPoint> trend = new ArrayList<>();
        for (int i = 6; i >= 0; i--) {
            LocalDate d = today.minusDays(i);
            Instant from = d.atStartOfDay(zone).toInstant();
            Instant to = d.plusDays(1).atStartOfDay(zone).toInstant();
            trend.add(new TrendPoint(d.format(DAY), orders.sumTotalByStoreBetween(storeId, excluded, from, to)));
        }

        Instant todayStart = today.atStartOfDay(zone).toInstant();
        Instant tomorrowStart = today.plusDays(1).atStartOfDay(zone).toInstant();

        return new DashboardSummary(
                products.countByStoreId(storeId),
                products.countByStoreIdAndStatus(storeId, CatalogStatus.ACTIVE),
                variants.sumQuantitySoldByStore(storeId),
                employees.countByStores_Id(storeId),
                orders.sumTotalByStoreBetween(storeId, excluded, todayStart, tomorrowStart),
                orders.countByStoreBetween(storeId, excluded, todayStart, tomorrowStart),
                orders.sumTotalByStore(storeId, excluded),
                orders.countByStoreExcluding(storeId, excluded),
                variants.countLowStockByStore(storeId),
                trend,
                top,
                overview
        );
    }

    /** "Product" for a default variant, "Product — Variant" otherwise. */
    private static String topName(ProductVariant v) {
        String product = v.getProduct() != null ? v.getProduct().getName() : v.getVariantName();
        return v.isDefault() ? product : product + " — " + v.getVariantName();
    }
}
