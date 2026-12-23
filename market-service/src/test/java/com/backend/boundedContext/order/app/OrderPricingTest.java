package com.backend.boundedContext.order.app;

import com.backend.boundedContext.order.OrderFixtures;
import com.backend.boundedContext.order.domain.Order;
import com.backend.boundedContext.order.domain.OrderCouponPolicy;
import com.backend.boundedContext.order.domain.OrderItemSpec;
import com.backend.boundedContext.order.domain.OrderPolicy;
import com.backend.boundedContext.order.out.OrderCouponPort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class OrderPricingTest {

    private static final Long BUYER_ID = 3L;
    private static final Long ORDER_ID = 500L;
    private static final Long CART_COUPON_ID = 7L;
    private static final String CODE = "ABCDEFGH23";
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 22, 10, 0);

    // 배송비 2,500원, 30,000원 이상 무료
    private static final OrderPolicy ORDER_POLICY = new OrderPolicy(15, 7, 99, 100, 1, 2500, 30000);

    @Mock OrderCouponPort orderCouponPort;

    private OrderPricing pricing(boolean couponEnabled) {
        return new OrderPricing(ORDER_POLICY, new OrderCouponPolicy(couponEnabled), orderCouponPort);
    }

    /** 장바구니 항목 1(상품 10) 20,000원, 항목 2(상품 11) 12,000원 → 합계 32,000원. 주문 항목 ID는 101, 102 */
    private Order savedOrder() {
        Order order = OrderFixtures.order(BUYER_ID, List.of(
                new OrderItemSpec(1L, 10L, 100L, 2L, "립스틱", "기본", "상점", 20_000, 1),
                new OrderItemSpec(2L, 11L, 110L, 2L, "쿠션", "기본", "상점", 12_000, 1)), NOW, 15);
        ReflectionTestUtils.setField(order, "id", ORDER_ID);
        ReflectionTestUtils.setField(order.getItems().get(0), "id", 101L);
        ReflectionTestUtils.setField(order.getItems().get(1), "id", 102L);
        return order;
    }

    private OrderCouponSelection coupons(Long cartItemId, Long cartCouponId) {
        return new OrderCouponSelection(List.of(new OrderCouponSelection.ProductCoupon(cartItemId, CODE)), cartCouponId);
    }

    @Test
    @DisplayName("상품 쿠폰 → 배송비 → 장바구니 쿠폰 순서: 배송비와 장바구니 쿠폰 모두 상품 쿠폰 할인 후 금액을 기준으로 한다")
    void apply_productAndCartCoupon() {
        Order order = savedOrder();
        given(orderCouponPort.reserveProductCoupon(BUYER_ID, CODE, ORDER_ID, 102L, 11L, 12_000, NOW)).willReturn(3_000L);
        given(orderCouponPort.reserveCartCoupon(BUYER_ID, CART_COUPON_ID, ORDER_ID, 29_000, NOW)).willReturn(4_000L);

        pricing(true).apply(order, coupons(2L, CART_COUPON_ID), NOW);

        assertThat(order.getItems()).extracting("discountAmount").containsExactly(0L, 3_000L);
        assertThat(order.getProductDiscountAmount()).isEqualTo(3_000);
        assertThat(order.getShippingFee()).isEqualTo(2_500);   // 할인 전 32,000원이면 무료, 할인 후 29,000원이라 유료
        assertThat(order.getCartCouponDiscountAmount()).isEqualTo(4_000);
        assertThat(order.getPayAmount()).isEqualTo(32_000 - 3_000 - 4_000 + 2_500);

        InOrder inOrder = inOrder(orderCouponPort);
        inOrder.verify(orderCouponPort).reserveProductCoupon(BUYER_ID, CODE, ORDER_ID, 102L, 11L, 12_000, NOW);
        inOrder.verify(orderCouponPort).reserveCartCoupon(BUYER_ID, CART_COUPON_ID, ORDER_ID, 29_000, NOW);
    }

    @Test
    @DisplayName("장바구니 쿠폰 할인은 무료 배송 기준에 영향을 주지 않는다")
    void apply_cartCouponDoesNotAffectShippingFee() {
        Order order = savedOrder();
        given(orderCouponPort.reserveCartCoupon(BUYER_ID, CART_COUPON_ID, ORDER_ID, 32_000, NOW)).willReturn(5_000L);

        pricing(true).apply(order, new OrderCouponSelection(List.of(), CART_COUPON_ID), NOW);

        assertThat(order.getShippingFee()).isZero();
        assertThat(order.getPayAmount()).isEqualTo(27_000);
    }

    @Test
    @DisplayName("쿠폰이 없으면 쿠폰을 예약하지 않고 배송비만 반영한다")
    void apply_withoutCoupon() {
        Order order = OrderFixtures.order(BUYER_ID, List.of(
                new OrderItemSpec(1L, 10L, 100L, 2L, "립스틱", "기본", "상점", 10_000, 1)), NOW, 15);

        pricing(true).apply(order, OrderCouponSelection.NONE, NOW);

        assertThat(order.getPayAmount()).isEqualTo(12_500);
        verifyNoInteractions(orderCouponPort);
    }

    @Test
    @DisplayName("주문에 없는 장바구니 항목에 상품 쿠폰을 지정하면 쿠폰을 예약하지 않고 CART_ITEM_NOT_FOUND")
    void apply_unknownCartItem() {
        assertThatThrownBy(() -> pricing(true).apply(savedOrder(), coupons(99L, CART_COUPON_ID), NOW))
                .extracting("resultCode").asString().endsWith("-CART_ITEM_NOT_FOUND");
        verifyNoInteractions(orderCouponPort);
    }

    @Test
    @DisplayName("쿠폰 적용이 꺼져 있으면 쿠폰을 보낸 주문만 409-ORDER_COUPON_NOT_AVAILABLE")
    void validateCouponsAvailable() {
        OrderCouponSelection cartCoupon = new OrderCouponSelection(List.of(), CART_COUPON_ID);

        assertThatThrownBy(() -> pricing(false).validateCouponsAvailable(cartCoupon))
                .extracting("resultCode").isEqualTo("409-ORDER_COUPON_NOT_AVAILABLE");
        assertThatCode(() -> pricing(false).validateCouponsAvailable(OrderCouponSelection.NONE)).doesNotThrowAnyException();
        assertThatCode(() -> pricing(true).validateCouponsAvailable(cartCoupon)).doesNotThrowAnyException();
    }
}
