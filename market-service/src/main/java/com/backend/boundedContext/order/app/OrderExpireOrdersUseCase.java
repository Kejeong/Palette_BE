package com.backend.boundedContext.order.app;

import com.backend.boundedContext.order.domain.Order;
import com.backend.boundedContext.order.domain.OrderPolicy;
import com.backend.boundedContext.order.out.OrderRepository;
import com.backend.shared.order.dto.OrderCancelType;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/** 결제 시간이 지난 주문을 취소한다. */
@Component
@RequiredArgsConstructor
public class OrderExpireOrdersUseCase {

    private static final String EXPIRED_REASON = "결제 시간 만료";

    private final OrderRepository orderRepository;
    private final OrderPolicy orderPolicy;
    private final OrderLocker orderLocker;
    private final OrderCancelSupport orderCancelSupport;

    public List<Long> findTargetIds(LocalDateTime now, Long afterId, int limit) {
        LocalDateTime expiredBefore = now.minusMinutes(orderPolicy.getExpireGraceMinutes());
        return orderRepository.findExpireTargetIds(Order.PAYMENT_PENDING_STATUSES, expiredBefore, afterId, PageRequest.of(0, limit));
    }

    public boolean expire(Long orderId, LocalDateTime now) {
        // 대상을 조회한 뒤 결제나 취소가 먼저 반영됐을 수 있어, 잠근 뒤 다시 확인한다
        Optional<Order> found = orderLocker.lockWithProducts(orderId);
        if (found.isEmpty() || !found.get().isExpirable(now, orderPolicy.getExpireGraceMinutes())) {
            return false;
        }

        orderCancelSupport.cancel(found.get(), OrderCancelType.EXPIRED, EXPIRED_REASON, now);
        return true;
    }
}
