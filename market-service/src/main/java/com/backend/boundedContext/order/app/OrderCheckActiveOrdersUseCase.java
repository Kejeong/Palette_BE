package com.backend.boundedContext.order.app;

import com.backend.boundedContext.order.domain.Order;
import com.backend.boundedContext.order.out.OrderRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 진행 중인 주문이 있는지 확인한다. 회원 탈퇴처럼 다른 컨텍스트의 검사에 쓴다. */
@Component
@RequiredArgsConstructor
public class OrderCheckActiveOrdersUseCase {

    private final OrderRepository orderRepository;

    /**
     * 구매자에게 진행 중인 주문이 있는지. 환불을 기다리는 반품 주문도 포함한다.
     * 환불 전 금액은 예치금 잔액에 보이지 않아, 빠뜨리면 탈퇴한 회원의 지갑으로 환불될 수 있다.
     */
    public boolean hasActiveOrders(Long buyerId) {
        return orderRepository.existsActiveOrRefundPendingByBuyerId(buyerId, Order.ACTIVE_STATUSES);
    }

    public boolean hasActiveSales(Long sellerId) {
        return orderRepository.existsSalesBySellerIdAndStatusIn(sellerId, Order.ACTIVE_STATUSES);
    }
}
