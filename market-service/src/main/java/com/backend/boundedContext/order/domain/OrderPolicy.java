package com.backend.boundedContext.order.domain;

import lombok.Getter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** 주문 정책 값 */
@Component
@Getter
public class OrderPolicy {
    // 주문 후 결제할 수 있는 시간(분)
    private final int expireMinutes;

    // 배송 완료 후 자동 구매 확정까지 걸리는 일수
    private final int autoConfirmDays;

    // 장바구니 항목 하나의 최대 수량
    private final int cartMaxQuantity;

    // 주문 스케줄러가 한 번에 조회하는 주문 수
    private final int schedulerBatchSize;

    // 만료 시각이 지나고 취소하기까지 기다리는 시간(분). 만료 직전에 시작한 결제가 끝날 시간을 준다
    private final int expireGraceMinutes;

    // 주문당 한 번 받는 배송비(원)
    private final long shippingFee;

    // 무료 배송 기준 금액(원)
    private final long freeShippingThreshold;

    public OrderPolicy(
            @Value("${custom.order.expireMinutes}") int expireMinutes,
            @Value("${custom.order.autoConfirmDays}") int autoConfirmDays,
            @Value("${custom.order.cartMaxQuantity}") int cartMaxQuantity,
            @Value("${custom.order.schedulerBatchSize}") int schedulerBatchSize,
            @Value("${custom.order.expireGraceMinutes}") int expireGraceMinutes,
            @Value("${custom.order.shippingFee}") long shippingFee,
            @Value("${custom.order.freeShippingThreshold}") long freeShippingThreshold
    ) {
        this.expireMinutes = expireMinutes;
        this.autoConfirmDays = autoConfirmDays;
        this.cartMaxQuantity = cartMaxQuantity;
        this.schedulerBatchSize = schedulerBatchSize;
        this.expireGraceMinutes = expireGraceMinutes;
        this.shippingFee = shippingFee;
        this.freeShippingThreshold = freeShippingThreshold;
    }

    /**
     * 배송비를 정한다. 장바구니와 주문 생성이 같은 규칙을 쓰도록 여기에만 둔다.
     *
     * @param baseAmount 상품 쿠폰 할인 후 상품 금액 합계. 장바구니 쿠폰 할인은 빼지 않는다
     */
    public long shippingFeeFor(long baseAmount) {
        return baseAmount >= freeShippingThreshold ? 0 : shippingFee;
    }

    /** 무료 배송까지 남은 금액. 이미 무료 배송이면 0이다. */
    public long remainingForFreeShipping(long baseAmount) {
        return Math.max(0, freeShippingThreshold - baseAmount);
    }
}
