package com.backend.boundedContext.order.app;

import com.backend.boundedContext.order.out.OrderItemRepository;
import com.backend.shared.order.dto.OrderStatus;
import com.backend.shared.order.dto.ReviewableOrderItemDto;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Optional;

/** 구매자가 구매 확정한 주문 항목을 찾는다. 리뷰를 쓸 수 있는지 확인할 때 쓴다. */
@Component
@RequiredArgsConstructor
public class OrderFindConfirmedOrderItemUseCase {

    private final OrderItemRepository orderItemRepository;

    public Optional<ReviewableOrderItemDto> find(Long buyerId, Long orderItemId) {
        if (buyerId == null || orderItemId == null) {
            return Optional.empty();
        }
        return orderItemRepository.findReviewableItem(buyerId, orderItemId, OrderStatus.CONFIRMED);
    }
}
