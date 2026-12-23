package com.backend.boundedContext.order.out;

import java.time.LocalDateTime;

/** 주문이 쓰는 쿠폰 기능. 오류 코드는 CouponApi에 있다. */
public interface OrderCouponPort {

    /** 상품 쿠폰을 주문 항목에 예약하고 할인액을 돌려준다. */
    long reserveProductCoupon(Long buyerId, String code, Long orderId, Long orderItemId, Long productId, long lineAmount,
                              LocalDateTime now);

    /**
     * 장바구니 쿠폰을 주문에 예약하고 할인액을 돌려준다.
     *
     * @param orderAmount 상품 쿠폰 할인 후 상품 금액 합계
     */
    long reserveCartCoupon(Long buyerId, Long couponId, Long orderId, long orderAmount, LocalDateTime now);

    /** 예약한 쿠폰을 지금도 쓸 수 있는지 확인한다. 쓸 수 없으면 409-COUPON_NOT_ACTIVE */
    void validateReservedCouponsUsable(Long orderId, LocalDateTime now);

    /** 예약한 쿠폰을 사용 처리한다. 이미 결제됐으므로 그사이 쿠폰이 중지됐어도 실패하지 않는다. */
    void useReservedCoupons(Long orderId, LocalDateTime now);

    /** 결제 전에 취소된 주문의 쿠폰 예약을 해제한다. */
    void releaseReservedCoupons(Long orderId, LocalDateTime now);
}
