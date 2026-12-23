package com.backend.boundedContext.order.app;

import com.backend.boundedContext.order.domain.Order;
import com.backend.boundedContext.order.out.OrderRepository;
import com.backend.global.exception.DomainException;
import com.backend.shared.payment.dto.PaymentAttemptDto;
import com.backend.shared.payment.dto.PaymentAttemptStatus;
import com.backend.shared.payment.out.PaymentApi;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 승인한 반품이 실제로 환불됐는지 확인한다 (스케줄러).
 * 환불은 이벤트로 결제 서비스에 맡기므로, 이벤트가 유실되면 다시 확인해야만 알 수 있다.
 * 결제 조회는 HTTP라 트랜잭션 밖에서 하고, 결과를 기록할 때만 주문을 잠근다.
 */
@Slf4j
@Component
public class OrderCheckRefundsUseCase {

    private final OrderRepository orderRepository;
    private final PaymentApi paymentApi;
    private final TransactionTemplate transaction;
    private final int refundCheckSeconds;
    private final int refundAlertMinutes;

    public OrderCheckRefundsUseCase(OrderRepository orderRepository, PaymentApi paymentApi,
                                    PlatformTransactionManager transactionManager,
                                    @Value("${custom.order.refundCheckSeconds}") int refundCheckSeconds,
                                    @Value("${custom.order.refundAlertMinutes}") int refundAlertMinutes) {
        this.orderRepository = orderRepository;
        this.paymentApi = paymentApi;
        this.transaction = new TransactionTemplate(transactionManager);
        this.refundCheckSeconds = refundCheckSeconds;
        this.refundAlertMinutes = refundAlertMinutes;
    }

    public List<Long> findTargetIds(LocalDateTime now, Long afterId, int limit) {
        return orderRepository.findRefundCheckTargetIds(now.minusSeconds(refundCheckSeconds), afterId, PageRequest.of(0, limit));
    }

    /**
     * 주문 한 건을 확인한다. 환불 시각을 기록했으면 true다.
     * 결제 서비스를 조회하지 못하면 다음 실행에서 다시 확인한다.
     */
    public boolean check(Long orderId, LocalDateTime now) {
        Optional<Order> found = orderRepository.findById(orderId);
        if (found.isEmpty() || !found.get().isRefundPending()) {
            return false;
        }
        Order order = found.get();

        List<PaymentAttemptDto> attempts;
        try {
            attempts = paymentApi.getPaymentAttempts(orderId);
        } catch (DomainException e) {
            log.warn("반품 환불 확인 중 결제 조회에 실패했습니다: orderId={}, reason={}", orderId, e.getResultCode());
            alertIfStale(order, now);
            return false;
        }

        Optional<LocalDateTime> refundedAt = attempts.stream()
                .filter(attempt -> attempt.status() == PaymentAttemptStatus.REFUNDED)
                .map(PaymentAttemptDto::refundedAt)
                .filter(Objects::nonNull)
                .findFirst();
        if (refundedAt.isEmpty()) {
            alertIfStale(order, now);
            return false;
        }

        // 그사이 다른 실행이 먼저 기록했을 수 있어, 잠근 뒤 다시 확인한다
        return Boolean.TRUE.equals(transaction.execute(status -> orderRepository.findByIdForUpdate(orderId)
                .map(locked -> locked.markRefunded(refundedAt.get()))
                .orElse(false)));
    }

    /**
     * 오래 환불되지 않은 주문을 ERROR 로그로 알린다. 돈이 묶여 있어 사람이 확인해야 한다.
     * 스케줄러가 돌 때마다 반복되지 않도록 주문마다 한 번만 알린다.
     */
    private void alertIfStale(Order order, LocalDateTime now) {
        LocalDateTime returnedAt = order.getOrderReturn().getReturnedAt();
        if (order.getOrderReturn().getRefundAlertedAt() != null || returnedAt == null
                || now.isBefore(returnedAt.plusMinutes(refundAlertMinutes))) {
            return;
        }
        boolean first = Boolean.TRUE.equals(transaction.execute(status -> orderRepository.findByIdForUpdate(order.getId())
                .map(locked -> locked.markRefundAlerted(now))
                .orElse(false)));
        if (first) {
            log.error("반품 승인 후 {}분이 지나도 환불되지 않았습니다: orderId={}, returnedAt={}",
                    refundAlertMinutes, order.getId(), returnedAt);
        }
    }
}
