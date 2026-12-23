package com.backend.boundedContext.order.app;

import com.backend.boundedContext.order.domain.Order;
import com.backend.global.exception.DomainException;
import com.backend.shared.payment.dto.PayResultDto;

/**
 * 결제를 요청하고 주문에 반영한 결과.
 * default 없이 switch로 나누면 빠뜨린 결과를 컴파일러가 알려 준다.
 */
public sealed interface PaymentOutcome {

    /** 결제가 주문에 반영됐다. */
    record Paid(Order order, Long paymentId) implements PaymentOutcome {
    }

    /** 잔액이 부족하거나 주문이 만료돼 결제되지 않았다. */
    record Failed(Order order, PayResultDto result) implements PaymentOutcome {
    }

    /** 결제됐지만 주문에 반영할 수 없어 결제 취소를 요청했다. */
    record NotReflected() implements PaymentOutcome {
    }

    /** 결제 서비스가 요청을 거절해 결제되지 않았다. */
    record Rejected(DomainException cause) implements PaymentOutcome {
    }

    /** 결제됐는지 알 수 없다. 주문은 PAYING으로 남는다. */
    record Unknown() implements PaymentOutcome {
    }
}
