package com.backend.boundedContext.order.app;

import com.backend.boundedContext.order.domain.Order;
import com.backend.boundedContext.order.domain.OrderPolicy;
import com.backend.boundedContext.order.out.OrderRepository;
import com.backend.shared.order.dto.ConfirmType;
import com.backend.shared.order.dto.OrderStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/** 배송 완료 후 일정 기간이 지난 주문을 자동으로 구매 확정한다. */
@Component
@RequiredArgsConstructor
public class OrderAutoConfirmOrdersUseCase {

    private final OrderRepository orderRepository;
    private final OrderPolicy orderPolicy;
    private final OrderConfirmSupport orderConfirmSupport;

    public List<Long> findTargetIds(LocalDateTime now, Long afterId, int limit) {
        LocalDateTime before = now.minusDays(orderPolicy.getAutoConfirmDays());
        return orderRepository.findAutoConfirmTargetIds(OrderStatus.PAID, before, afterId, PageRequest.of(0, limit));
    }

    /**
     * 주문 한 건을 확정한다.
     * 대상을 조회한 뒤 반품 요청이나 수동 확정이 먼저 반영됐을 수 있어, 잠근 뒤 다시 확인한다.
     */
    public boolean autoConfirm(Long orderId, LocalDateTime now) {
        Optional<Order> found = orderRepository.findByIdForUpdate(orderId);
        if (found.isEmpty() || !found.get().isAutoConfirmable(now, orderPolicy.getAutoConfirmDays())) {
            return false;
        }

        orderConfirmSupport.confirm(found.get(), ConfirmType.AUTO, now);
        return true;
    }
}
