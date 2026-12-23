package com.backend.boundedContext.order.app;

import com.backend.boundedContext.order.domain.Order;
import com.backend.global.exception.DomainException;
import com.backend.shared.payment.dto.PayResultDto;

/**
 * 결제를 요청하고 주문에 반영한 결과 (OrderPaymentSupport가 만든다).
 * 종류가 이 다섯 가지로 정해져 있어, default 없이 switch로 나누면 빠뜨린 결과를 컴파일러가 알려 준다.
 * order는 반영 트랜잭션이 끝난 뒤의 주문이다.
 */
public sealed interface PaymentOutcome {

    /** 이 멱등키의 결제로 주문이 PAID다 (다른 쪽이 먼저 반영한 경우 포함) */
    record Paid(Order order, Long paymentId) implements PaymentOutcome {
    }

    /** payment가 실패로 판단했다 (잔액 부족, 주문 만료). 돈은 움직이지 않았다 */
    record Failed(Order order, PayResultDto result) implements PaymentOutcome {
    }

    /** 결제는 됐지만 주문에 반영할 수 없어 결제 취소(보상)를 요청했다. 취소에 실패했으면 ERROR 로그가 남아 있다 */
    record NotReflected() implements PaymentOutcome {
    }

    /** payment가 요청을 거절했다(4xx 등). 돈은 움직이지 않았다. cause는 payment가 준 오류 그대로다 */
    record Rejected(DomainException cause) implements PaymentOutcome {
    }

    /** 결과를 모른다. 주문은 PAYING이고 재확인 스케줄러가 같은 키로 정리한다 */
    record Unknown() implements PaymentOutcome {
    }
}
