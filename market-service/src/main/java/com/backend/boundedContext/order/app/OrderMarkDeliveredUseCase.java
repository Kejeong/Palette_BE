package com.backend.boundedContext.order.app;

import com.backend.boundedContext.order.domain.Order;
import com.backend.boundedContext.order.out.OrderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Optional;

/** 배송 완료 이벤트를 주문에 반영한다. 구매 확정과 겹칠 수 있어 주문을 잠근다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class OrderMarkDeliveredUseCase {

    private final OrderRepository orderRepository;

    public void markDelivered(Long orderId, LocalDateTime deliveredAt) {
        Optional<Order> found = orderRepository.findByIdForUpdate(orderId);
        if (found.isEmpty()) {
            // 다시 처리해도 주문은 없으므로, 예외를 던져 재시도하지 않고 넘어간다
            log.warn("배송 완료 이벤트의 주문이 없습니다: orderId={}", orderId);
            return;
        }

        Order order = found.get();
        order.markDelivered(deliveredAt);
        log.info("배송 완료 반영: orderId={}, deliveredAt={}", orderId, order.getDeliveredAt());
    }
}
