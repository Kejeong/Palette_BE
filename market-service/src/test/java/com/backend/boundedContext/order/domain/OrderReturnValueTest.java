package com.backend.boundedContext.order.domain;

import com.backend.shared.order.dto.ReturnReasonCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * OrderReturn 값 객체. 주문 상태까지 확인하는 규칙은 OrderReturnTest, OrderAdminReturnTest에서 본다.
 */
class OrderReturnValueTest {

    private static final LocalDateTime REQUESTED_AT = LocalDateTime.of(2026, 12, 1, 10, 0);
    private static final OrderReturn REQUESTED = OrderReturn.request(ReturnReasonCode.DEFECTIVE, "파손", REQUESTED_AT);

    @Test
    @DisplayName("반품을 요청하지 않은 상태는 요청 전이고 환불 대기도 아니다")
    void none() {
        assertThat(OrderReturn.NONE.isRequested()).isFalse();
        assertThat(OrderReturn.NONE.isRefundPending()).isFalse();
        assertThat(OrderReturn.NONE).hasAllNullFieldsOrProperties();
    }

    @Test
    @DisplayName("승인하면 환불 대기가 되고, 환불하면 끝난다. 요청 정보와 앞 단계의 객체는 그대로다")
    void approveThenRefund() {
        OrderReturn approved = REQUESTED.approve(REQUESTED_AT.plusDays(1));
        OrderReturn refunded = approved.refund(REQUESTED_AT.plusDays(2));

        assertThat(REQUESTED.isRefundPending()).isFalse();
        assertThat(approved.isRefundPending()).isTrue();
        assertThat(refunded.isRefundPending()).isFalse();
        assertThat(refunded.getReturnedAt()).isEqualTo(REQUESTED_AT.plusDays(1));
        assertThat(refunded.getReason()).isEqualTo("파손");
        assertThat(OrderReturn.NONE).hasAllNullFieldsOrProperties();
    }

    @Test
    @DisplayName("거절해도 요청한 기록은 남는다")
    void reject_keepsRequest() {
        OrderReturn rejected = REQUESTED.reject("사용 흔적", REQUESTED_AT.plusDays(1));

        assertThat(rejected.isRequested()).isTrue();
        assertThat(rejected.getRejectReason()).isEqualTo("사용 흔적");
        assertThat(rejected.isRefundPending()).isFalse();
    }

    @Test
    @DisplayName("거절 사유가 없으면 오류")
    void reject_withoutReason() {
        assertThatThrownBy(() -> REQUESTED.reject(" ", REQUESTED_AT)).isInstanceOf(IllegalArgumentException.class);
    }
}
