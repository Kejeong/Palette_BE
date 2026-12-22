package com.backend.boundedContext.order.app;

import com.backend.boundedContext.order.domain.Order;
import com.backend.boundedContext.order.domain.OrderCouponPolicy;
import com.backend.boundedContext.order.domain.OrderErrorCode;
import com.backend.boundedContext.order.domain.OrderItem;
import com.backend.boundedContext.order.domain.OrderPolicy;
import com.backend.boundedContext.order.out.OrderCouponPort;
import com.backend.global.exception.DomainException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * 새 주문에 쿠폰 할인과 배송비를 반영한다. 금액 계산식은 OrderAmounts에 있고, 여기서는 반영 순서를 정한다.
 * <ol>
 *     <li>상품 쿠폰 할인 (지정한 항목 1개에 예약, 할인액은 그 항목 금액 이하)</li>
 *     <li>배송비 (상품 쿠폰 할인 후 상품 금액 합계 기준). 쿠폰이 없어도 반영한다</li>
 *     <li>장바구니 쿠폰 할인 (상품 쿠폰 할인 후 상품 금액 합계 기준. 배송비와 무관)</li>
 * </ol>
 */
@Component
@RequiredArgsConstructor
public class OrderPricing {

    private final OrderPolicy orderPolicy;
    private final OrderCouponPolicy orderCouponPolicy;
    private final OrderCouponPort orderCouponPort;

    // 쿠폰 적용이 꺼져 있을 때 쿠폰을 보내면 409 (할인 없이 결제되는 일이 없게, 재고를 건드리기 전에 막는다)
    public void validateCouponsAvailable(OrderCouponSelection coupons) {
        if (!coupons.isEmpty() && !orderCouponPolicy.isCouponEnabled()) {
            throw new DomainException(OrderErrorCode.ORDER_COUPON_NOT_AVAILABLE);
        }
    }

    /**
     * 쿠폰을 예약하고 할인과 배송비를 주문에 반영한다.
     * 쿠폰 예약에 주문 ID와 주문 항목 ID가 필요하므로 주문을 저장한 뒤, 같은 트랜잭션에서 부른다.
     */
    public void apply(Order order, OrderCouponSelection coupons, LocalDateTime now) {
        applyProductCoupons(order, coupons, now);
        applyShippingFee(order);
        applyCartCoupon(order, coupons, now);
    }

    private void applyProductCoupons(Order order, OrderCouponSelection coupons, LocalDateTime now) {
        for (OrderCouponSelection.ProductCoupon selection : coupons.productCoupons()) {
            OrderItem target = order.getItems().stream()
                    .filter(item -> selection.cartItemId().equals(item.getCartItemId()))
                    .findFirst()
                    .orElseThrow(() -> new DomainException(OrderErrorCode.CART_ITEM_NOT_FOUND));

            long discount = orderCouponPort.reserveProductCoupon(order.getBuyerId(), selection.code(), order.getId(),
                    target.getId(), target.getProductId(), target.getLineAmount(), now);
            order.applyProductCouponDiscount(target.getId(), discount);
        }
    }

    private void applyShippingFee(Order order) {
        order.applyShippingFee(orderPolicy.shippingFeeFor(order.getProductSubtotal()));
    }

    private void applyCartCoupon(Order order, OrderCouponSelection coupons, LocalDateTime now) {
        if (coupons.cartCouponId() == null) {
            return;
        }
        long discount = orderCouponPort.reserveCartCoupon(order.getBuyerId(), coupons.cartCouponId(), order.getId(),
                order.getProductSubtotal(), now);
        order.applyCartCouponDiscount(discount);
    }
}
