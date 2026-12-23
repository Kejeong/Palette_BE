package com.backend.boundedContext.order.out;

import com.backend.boundedContext.order.domain.Order;
import com.backend.boundedContext.order.domain.ReturnFilter;
import com.backend.shared.order.dto.OrderStatus;
import org.springframework.data.jpa.domain.Specification;

import java.time.LocalDate;
import java.util.Collection;

/** 주문 목록의 조회 조건 */
public final class OrderSpecifications {

    private OrderSpecifications() {
    }

    public static Specification<Order> buyerEquals(Long buyerId) {
        return (root, query, cb) -> cb.equal(root.get("buyerId"), buyerId);
    }

    /** 상태를 고르지 않았으면 모든 상태를 조회한다. */
    public static Specification<Order> statusIn(Collection<OrderStatus> statuses) {
        if (statuses == null || statuses.isEmpty()) return Specification.unrestricted();
        return (root, query, cb) -> root.get("status").in(statuses);
    }

    public static Specification<Order> orderedFrom(LocalDate from) {
        if (from == null) return Specification.unrestricted();
        return (root, query, cb) -> cb.greaterThanOrEqualTo(root.get("createdAt"), from.atStartOfDay());
    }

    /** 종료일 당일의 주문도 포함한다. */
    public static Specification<Order> orderedTo(LocalDate to) {
        if (to == null) return Specification.unrestricted();
        return (root, query, cb) -> cb.lessThan(root.get("createdAt"), to.plusDays(1).atStartOfDay());
    }

    /** 관리자 반품 목록의 조건. 부분 인덱스 idx_market_order_return_requested를 쓰므로 조건을 바꿀 때 함께 확인한다. */
    public static Specification<Order> returnFilter(ReturnFilter filter) {
        Specification<Order> requested = (root, query, cb) -> cb.isNotNull(root.get("orderReturn").get("requestedAt"));
        return switch (filter) {
            case REQUESTED -> requested.and((root, query, cb) -> cb.equal(root.get("status"), OrderStatus.RETURN_REQUESTED));
            case RETURNED -> requested.and((root, query, cb) -> cb.equal(root.get("status"), OrderStatus.RETURNED));
            case REJECTED -> requested.and((root, query, cb) -> cb.isNotNull(root.get("orderReturn").get("rejectedAt")));
            case ALL -> requested;
        };
    }
}
