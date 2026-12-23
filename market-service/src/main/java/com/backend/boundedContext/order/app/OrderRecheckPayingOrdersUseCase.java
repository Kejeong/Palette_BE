package com.backend.boundedContext.order.app;

import com.backend.boundedContext.order.domain.Order;
import com.backend.boundedContext.order.out.OrderRepository;
import com.backend.shared.order.dto.OrderStatus;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 결과를 모르는 결제 중 주문을 정리한다 (스케줄러).
 * 조회하지 않고 같은 키로 결제를 다시 요청한다. 처음 요청이 늦게 도착할 수 있어 "결제 없음"이라는 조회 결과는 믿을 수 없고,
 * 같은 키로 다시 요청하면 두 번 결제되지 않고 처음 결과를 받기 때문이다.
 */
@Slf4j
@Component
public class OrderRecheckPayingOrdersUseCase {

    private final OrderRepository orderRepository;
    private final OrderPaymentSupport orderPaymentSupport;
    private final int payingRecheckSeconds;
    private final int payingAlertMinutes;

    public OrderRecheckPayingOrdersUseCase(OrderRepository orderRepository, OrderPaymentSupport orderPaymentSupport,
                                           @Value("${custom.order.payingRecheckSeconds}") int payingRecheckSeconds,
                                           @Value("${custom.order.payingAlertMinutes}") int payingAlertMinutes) {
        this.orderRepository = orderRepository;
        this.orderPaymentSupport = orderPaymentSupport;
        this.payingRecheckSeconds = payingRecheckSeconds;
        this.payingAlertMinutes = payingAlertMinutes;
    }

    public List<Long> findTargetIds(LocalDateTime now, Long afterId, int limit) {
        return orderRepository.findPayingRecheckTargetIds(now.minusSeconds(payingRecheckSeconds), afterId, PageRequest.of(0, limit));
    }

    /**
     * 주문 한 건을 재확인한다. 결과가 정해졌으면 true, 아직 모르거나 이미 정리됐으면 false다.
     * 주문은 잠그지 않고 읽는다. 결과를 반영할 때 OrderPaymentSupport가 잠그고 다시 확인한다.
     */
    public boolean recheck(Long orderId, LocalDateTime now) {
        Optional<Order> found = orderRepository.findById(orderId);
        if (found.isEmpty() || found.get().getStatus() != OrderStatus.PAYING) {
            return false;
        }
        Order order = found.get();

        PaymentOutcome outcome = orderPaymentSupport.recheckAndApply(orderPaymentSupport.toPayCommand(order), now);

        return switch (outcome) {
            case PaymentOutcome.Unknown ignored -> keepPaying(order, now);
            case PaymentOutcome.Rejected rejected -> finishRejected(orderId, rejected);
            case PaymentOutcome.Paid ignored -> true;
            case PaymentOutcome.Failed ignored -> true;
            case PaymentOutcome.NotReflected ignored -> true;
        };
    }

    /** 다음 재확인에서 다시 시도하도록 PAYING으로 둔다. */
    private boolean keepPaying(Order order, LocalDateTime now) {
        alertIfStale(order, now);
        return false;
    }

    private boolean finishRejected(Long orderId, PaymentOutcome.Rejected rejected) {
        log.warn("결제 재확인 요청이 거절돼 결제 실패로 반영했습니다: orderId={}, reason={}",
                orderId, rejected.cause().getResultCode());
        return true;
    }

    /** 오래 결제 중인 주문은 사람이 확인해야 하므로 ERROR 로그로 알린다. */
    private void alertIfStale(Order order, LocalDateTime now) {
        LocalDateTime startedAt = order.getPayingStartedAt();
        if (startedAt != null && !now.isBefore(startedAt.plusMinutes(payingAlertMinutes))) {
            log.error("결제 중 상태가 {}분 넘게 정리되지 않았습니다: orderId={}, key={}, payingStartedAt={}",
                    payingAlertMinutes, order.getId(), order.getPaymentIdempotencyKey(), startedAt);
        }
    }
}
