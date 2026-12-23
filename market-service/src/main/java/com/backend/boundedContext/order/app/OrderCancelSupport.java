package com.backend.boundedContext.order.app;

import com.backend.boundedContext.order.domain.Order;
import com.backend.boundedContext.order.domain.OrderItem;
import com.backend.shared.order.dto.OrderCancelType;
import com.backend.shared.product.dto.StockRestoreReason;
import com.backend.boundedContext.order.out.OrderCouponPort;
import com.backend.shared.product.out.ProductApi;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * 결제 전 주문의 취소 처리. 구매자 취소, 결제 만료, 상품 판매 중지가 함께 쓴다.
 * 예약된 쿠폰을 해제하고 재고를 되돌린다.
 */
@Component
@RequiredArgsConstructor
public class OrderCancelSupport {

    private final ProductApi productApi;
    private final OrderCouponPort orderCouponPort;

    public void cancel(Order order, OrderCancelType cancelType, String reason, LocalDateTime now) {
        order.cancel(cancelType, reason, now);

        // 주문 생성과 같은 순서(쿠폰 → 재고)로 잠가야 데드락이 나지 않는다
        orderCouponPort.releaseReservedCoupons(order.getId(), now);
        productApi.restoreStock(
                order.getItems().stream()
                        .map(OrderItem::toStockChangeDto)
                        .toList(),
                StockRestoreReason.ORDER_RESTORE
        );
    }
}
