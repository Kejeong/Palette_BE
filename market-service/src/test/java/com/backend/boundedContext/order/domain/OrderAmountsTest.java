package com.backend.boundedContext.order.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OrderAmountsTest {

    @Test
    @DisplayName("처음에는 할인과 배송비가 0이고 결제 금액은 상품 금액 합계와 같다")
    void of() {
        OrderAmounts amounts = OrderAmounts.of(20_000);

        assertThat(amounts.getProductDiscountAmount()).isZero();
        assertThat(amounts.getCartCouponDiscountAmount()).isZero();
        assertThat(amounts.getShippingFee()).isZero();
        assertThat(amounts.getPayAmount()).isEqualTo(20_000);
    }

    @Test
    @DisplayName("결제 금액 = 상품 금액 합계 - 상품 쿠폰 할인 - 장바구니 쿠폰 할인 + 배송비")
    void payAmount() {
        OrderAmounts amounts = OrderAmounts.of(20_000)
                .withProductDiscount(3_000)
                .withShippingFee(2_500)
                .withCartCouponDiscount(1_000);

        assertThat(amounts.getProductSubtotal()).isEqualTo(17_000);
        assertThat(amounts.getPayAmountBeforeShipping()).isEqualTo(16_000);
        assertThat(amounts.getPayAmount()).isEqualTo(18_500);
    }

    @Test
    @DisplayName("금액을 바꾸면 새 객체를 돌려주고 원래 값은 그대로다")
    void immutable() {
        OrderAmounts original = OrderAmounts.of(20_000);

        OrderAmounts changed = original.withShippingFee(2_500);

        assertThat(changed.getPayAmount()).isEqualTo(22_500);
        assertThat(original).isEqualTo(OrderAmounts.of(20_000));
    }

    @Test
    @DisplayName("장바구니 쿠폰 할인은 0 이상이고 할인 후 상품 금액보다 작아야 한다 (배송비는 기준에 넣지 않는다)")
    void cartCouponDiscount_range() {
        OrderAmounts amounts = OrderAmounts.of(20_000).withProductDiscount(5_000).withShippingFee(2_500);

        assertThatThrownBy(() -> amounts.withCartCouponDiscount(-1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> amounts.withCartCouponDiscount(15_000)).isInstanceOf(IllegalArgumentException.class);
        assertThat(amounts.withCartCouponDiscount(14_999).getPayAmountBeforeShipping()).isEqualTo(1);
    }

    @Test
    @DisplayName("배송비는 음수일 수 없다")
    void shippingFee_negative() {
        assertThatThrownBy(() -> OrderAmounts.of(20_000).withShippingFee(-1)).isInstanceOf(IllegalArgumentException.class);
    }
}
