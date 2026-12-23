package com.backend.boundedContext.order.app;

import com.backend.boundedContext.order.out.OrderItemRepository;
import com.backend.boundedContext.order.out.ProductSalesQuantity;
import com.backend.shared.order.dto.OrderStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 상품 검색의 판매량순 정렬에 쓰는 판매량 집계.
 * 결제한 수량을 기준으로 한다. 구매 확정을 기준으로 하면 배송과 확정 기간만큼 순위가 늦게 바뀐다.
 */
@Service
@RequiredArgsConstructor
public class OrderSalesStatsUseCase {
    // 판매량에 포함하는 상태. 결제한 뒤 취소하거나 반품한 주문은 뺀다
    static final Set<OrderStatus> COUNTED = Set.of(OrderStatus.PAID, OrderStatus.CONFIRMED, OrderStatus.RETURN_REQUESTED);
    // 이 상태로 바뀌면 판매량이 달라진다
    static final Set<OrderStatus> CHANGING = Set.of(OrderStatus.PAID, OrderStatus.CANCELED, OrderStatus.RETURNED);

    private final OrderItemRepository orderItemRepository;

    /** 상품별 판매량. 판매가 없는 상품은 담지 않는다. */
    public Map<Long, Long> getSalesQuantities(Collection<Long> productIds, LocalDateTime paidSince) {
        if (productIds.isEmpty()) return Map.of();
        return orderItemRepository.sumQuantityByProductPaidSince(productIds, paidSince, COUNTED).stream()
                .collect(Collectors.toMap(ProductSalesQuantity::productId, ProductSalesQuantity::quantity));
    }

    /** 그사이(from 제외, to 포함) 판매량이 바뀌었을 수 있는 상품 */
    public List<Long> findProductIdsWithSalesChanged(LocalDateTime from, LocalDateTime to) {
        return orderItemRepository.findProductIdsWithStatusChangedBetween(from, to, CHANGING);
    }

    /** 그사이(from 제외, to 포함) 결제한 주문의 상품. 집계 기간이 지나 빠지는 판매를 찾을 때 쓴다. */
    public List<Long> findProductIdsPaidBetween(LocalDateTime from, LocalDateTime to) {
        return orderItemRepository.findProductIdsPaidBetween(from, to, COUNTED);
    }
}
