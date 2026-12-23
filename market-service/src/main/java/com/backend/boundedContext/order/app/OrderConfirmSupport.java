package com.backend.boundedContext.order.app;

import com.backend.boundedContext.order.domain.Order;
import com.backend.boundedContext.order.domain.OrderItem;
import com.backend.global.eventPublisher.EventPublisher;
import com.backend.shared.order.dto.ConfirmType;
import com.backend.shared.order.event.OrderConfirmedEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/** 구매 확정과 이벤트 발행. 수동 확정, 자동 확정, 반품 거절 후 즉시 확정이 함께 쓴다. */
@Component
@RequiredArgsConstructor
public class OrderConfirmSupport {

    private final EventPublisher eventPublisher;

    public void confirm(Order order, ConfirmType confirmType, LocalDateTime now) {
        order.confirm(confirmType, now);

        eventPublisher.publish(new OrderConfirmedEvent(
                order.getId(),
                order.getBuyerId(),
                order.getConfirmedAt(),
                confirmType,
                order.getItems().stream()
                        .map(OrderItem::toConfirmedOrderItemDto)
                        .toList()
        ));
    }
}
