package com.backend.boundedContext.order.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 주문 금액.
 * 결제 금액 = 상품 금액 합계 - 상품 쿠폰 할인 - 장바구니 쿠폰 할인 + 배송비
 * 값을 바꾸지 않고, 금액이 달라지면 결제 금액까지 다시 계산한 새 객체를 돌려준다.
 */
@Embeddable
@Getter
@EqualsAndHashCode
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class OrderAmounts {

    // 할인 전 상품 금액 합계
    @Column(name = "total_price", nullable = false)
    private long totalPrice;

    @Column(name = "product_discount_amount", nullable = false)
    private long productDiscountAmount;

    @Column(name = "cart_coupon_discount_amount", nullable = false)
    private long cartCouponDiscountAmount;

    // 주문을 만들 때 정하고 다시 계산하지 않는다
    @Column(name = "shipping_fee", nullable = false)
    private long shippingFee;

    @Column(name = "pay_amount", nullable = false)
    private long payAmount;

    private OrderAmounts(long totalPrice, long productDiscountAmount, long cartCouponDiscountAmount, long shippingFee) {
        this.totalPrice = totalPrice;
        this.productDiscountAmount = productDiscountAmount;
        this.cartCouponDiscountAmount = cartCouponDiscountAmount;
        this.shippingFee = shippingFee;
        this.payAmount = totalPrice - productDiscountAmount - cartCouponDiscountAmount + shippingFee;
    }

    /** 할인과 배송비를 반영하기 전 금액 */
    static OrderAmounts of(long totalPrice) {
        return new OrderAmounts(totalPrice, 0, 0, 0);
    }

    /** 할인액이 올바른지는 항목 금액을 아는 OrderItem이 확인한다. */
    OrderAmounts withProductDiscount(long productDiscountAmount) {
        return new OrderAmounts(totalPrice, productDiscountAmount, cartCouponDiscountAmount, shippingFee);
    }

    OrderAmounts withCartCouponDiscount(long cartCouponDiscountAmount) {
        // 장바구니 쿠폰 할인액은 최소 주문 금액보다 작아 0원이 될 수 없다. 여기에 걸리면 코드 오류다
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

    /** 상품 쿠폰 할인 후 상품 금액 */
    public long getProductSubtotal() {
        return totalPrice - productDiscountAmount;
    }

    /** 배송비를 뺀 결제 금액 */
    public long getPayAmountBeforeShipping() {
        return payAmount - shippingFee;
    }
}
