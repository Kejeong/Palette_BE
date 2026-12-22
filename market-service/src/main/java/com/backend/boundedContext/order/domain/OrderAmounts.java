package com.backend.boundedContext.order.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 주문 금액
 * 결제 금액 = 상품 금액 합계 - 상품 쿠폰 할인 - 장바구니 쿠폰 할인 + 배송비
 * 값을 바꾸지 않고, 금액이 달라지면 결제 금액까지 다시 계산한 새 객체를 돌려준다.
 */
@Embeddable
@Getter
@EqualsAndHashCode
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class OrderAmounts {

    // 상품 금액 합계 (단가 x 수량의 합, 할인 전)
    @Column(name = "total_price", nullable = false)
    private long totalPrice;

    // 상품 쿠폰 할인 합계 (항목별 할인의 합)
    @Column(name = "product_discount_amount", nullable = false)
    private long productDiscountAmount;

    // 장바구니 쿠폰 할인액
    @Column(name = "cart_coupon_discount_amount", nullable = false)
    private long cartCouponDiscountAmount;

    // 배송비. 주문 생성 때 할인 후 상품 금액으로 정하고 다시 계산하지 않는다
    @Column(name = "shipping_fee", nullable = false)
    private long shippingFee;

    // 결제 금액
    @Column(name = "pay_amount", nullable = false)
    private long payAmount;

    private OrderAmounts(long totalPrice, long productDiscountAmount, long cartCouponDiscountAmount, long shippingFee) {
        this.totalPrice = totalPrice;
        this.productDiscountAmount = productDiscountAmount;
        this.cartCouponDiscountAmount = cartCouponDiscountAmount;
        this.shippingFee = shippingFee;
        this.payAmount = totalPrice - productDiscountAmount - cartCouponDiscountAmount + shippingFee;
    }

    // 할인·배송비가 없는 금액
    static OrderAmounts of(long totalPrice) {
        return new OrderAmounts(totalPrice, 0, 0, 0);
    }

    // 할인액 범위는 항목 금액을 아는 OrderItem.applyCouponDiscount가 확인한다
    OrderAmounts withProductDiscount(long productDiscountAmount) {
        return new OrderAmounts(totalPrice, productDiscountAmount, cartCouponDiscountAmount, shippingFee);
    }

    OrderAmounts withCartCouponDiscount(long cartCouponDiscountAmount) {
        // 정책상 결제 금액이 0원이 되는 일은 없다(장바구니 쿠폰 할인액 < 최소 주문 금액 <= 상품 금액). 들어오면 코드 오류
        if (cartCouponDiscountAmount < 0 || cartCouponDiscountAmount >= getProductSubtotal()) {
            throw new IllegalArgumentException("장바구니 쿠폰 할인액이 올바르지 않습니다. productSubtotal=" + getProductSubtotal()
                    + ", cartCouponDiscountAmount=" + cartCouponDiscountAmount);
        }
        return new OrderAmounts(totalPrice, productDiscountAmount, cartCouponDiscountAmount, shippingFee);
    }

    OrderAmounts withShippingFee(long shippingFee) {
        if (shippingFee < 0) {
            throw new IllegalArgumentException("배송비가 올바르지 않습니다. shippingFee=" + shippingFee);
        }
        return new OrderAmounts(totalPrice, productDiscountAmount, cartCouponDiscountAmount, shippingFee);
    }

    // 할인 후 상품 금액 (장바구니 쿠폰 최소 주문 금액과 배송비의 기준)
    public long getProductSubtotal() {
        return totalPrice - productDiscountAmount;
    }

    // 배송비를 뺀 결제 금액 (쿠폰 할인 후)
    public long getPayAmountBeforeShipping() {
        return payAmount - shippingFee;
    }
}
