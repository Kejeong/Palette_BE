package com.backend.boundedContext.order.domain;

import com.backend.global.exception.DomainException;
import com.backend.shared.order.dto.ReturnReasonCode;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.With;

import java.time.LocalDateTime;

/**
 * 주문의 반품 정보 (요청 → 승인 또는 거절, 승인 → 환불).
 * 값을 바꾸지 않고, 단계가 진행되면 새 객체를 돌려준다.
 * 주문 상태는 Order가 확인하고 바꾼다.
 */
@Embeddable
@Getter
@With(AccessLevel.PRIVATE)
@EqualsAndHashCode
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class OrderReturn {

    /** 반품을 요청하지 않은 상태. 모든 값이 null이다. */
    static final OrderReturn NONE = new OrderReturn();

    @Column(name = "return_requested_at")
    private LocalDateTime requestedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "return_reason_code", length = 30)
    private ReturnReasonCode reasonCode;

    @Column(name = "return_reason", length = 300)
    private String reason;

    @Column(name = "return_rejected_at")
    private LocalDateTime rejectedAt;

    @Column(name = "return_reject_reason", length = 300)
    private String rejectReason;

    // 반품 승인 시각
    @Column(name = "returned_at")
    private LocalDateTime returnedAt;

    // 결제 서비스가 환불한 시각
    @Column(name = "refunded_at")
    private LocalDateTime refundedAt;

    // 환불 지연 알림을 한 번만 보내려고 남긴다
    @Column(name = "refund_alerted_at")
    private LocalDateTime refundAlertedAt;

    static OrderReturn request(ReturnReasonCode reasonCode, String reason, LocalDateTime now) {
        boolean noReason = reason == null || reason.isBlank();
        if (reasonCode == ReturnReasonCode.OTHER && noReason) {
            throw new DomainException(OrderErrorCode.RETURN_REASON_REQUIRED);
        }
        return NONE.withRequestedAt(now)
                .withReasonCode(reasonCode)
                .withReason(noReason ? null : reason);
    }

    OrderReturn approve(LocalDateTime now) {
        return withReturnedAt(now);
    }

    OrderReturn reject(String rejectReason, LocalDateTime now) {
        if (rejectReason == null || rejectReason.isBlank()) {
            throw new IllegalArgumentException("반품 거절 사유가 없습니다.");   // 요청 검증(@NotBlank)이 먼저 막는다
        }
        return withRejectedAt(now).withRejectReason(rejectReason);
    }

    OrderReturn refund(LocalDateTime refundedAt) {
        return withRefundedAt(refundedAt);
    }

    OrderReturn alertRefundDelay(LocalDateTime now) {
        return withRefundAlertedAt(now);
    }

    /** 거절된 뒤에도 true다. 반품은 주문당 한 번만 요청할 수 있다. */
    public boolean isRequested() {
        return requestedAt != null;
    }

    /** 승인됐지만 아직 환불되지 않았는지 */
    public boolean isRefundPending() {
        return returnedAt != null && refundedAt == null;
    }
}
