package com.backend.boundedContext.order;

import com.backend.boundedContext.order.domain.Order;
import com.backend.boundedContext.order.domain.OrderItemSpec;
import com.backend.boundedContext.order.domain.ShippingAddress;
import com.backend.boundedContext.order.in.dto.ShippingAddressRequest;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * 주문 테스트용 데이터
 */
public final class OrderFixtures {

    /** 배송지 값이 중요하지 않은 주문 생성 요청에 쓴다 */
    public static final ShippingAddressRequest SHIPPING_ADDRESS_REQUEST = new ShippingAddressRequest(
            "홍길동", "01012345678", "06236", "서울 강남구 테헤란로 1", "101호", "문 앞");

    private OrderFixtures() {
    }

    public static ShippingAddress shippingAddress() {
        return SHIPPING_ADDRESS_REQUEST.toShippingAddress();
    }

    /** 기본 배송지로 만든 결제 대기 주문 */
    public static Order order(Long buyerId, List<OrderItemSpec> specs, LocalDateTime now, int expireMinutes) {
        return order(buyerId, null, specs, now, expireMinutes);
    }

    /** 기본 배송지로 만든 결제 대기 주문 (멱등 키 포함) */
    public static Order order(Long buyerId, String idempotencyKey, List<OrderItemSpec> specs, LocalDateTime now, int expireMinutes) {
        return Order.create(buyerId, idempotencyKey, specs, shippingAddress(), now, expireMinutes);
    }

    /** 결제 대기 주문을 결제 완료로 바꾼다 */
    public static void pay(Order order, LocalDateTime now) {
        order.startPaying("ORDER-" + order.getId() + "-PAY-" + UUID.randomUUID(), now);
        order.completePayment(now);
    }
}
