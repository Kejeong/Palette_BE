package com.backend.boundedContext.order.domain;

import lombok.Getter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 주문에 쿠폰을 쓸 수 있는지 정한다.
 * 쿠폰에 문제가 생기면 환경변수 ORDER_COUPON_ENABLED=false로 꺼서, 쿠폰을 쓴 새 주문만 막을 수 있다.
 */
@Component
@Getter
public class OrderCouponPolicy {

    private final boolean couponEnabled;

    public OrderCouponPolicy(@Value("${custom.order.couponEnabled:true}") boolean couponEnabled) {
        this.couponEnabled = couponEnabled;
    }
}
