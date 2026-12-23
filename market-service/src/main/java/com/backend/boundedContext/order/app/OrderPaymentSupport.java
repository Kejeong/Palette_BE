package com.backend.boundedContext.order.app;

import com.backend.boundedContext.order.domain.Order;
import com.backend.boundedContext.order.domain.OrderItem;
import com.backend.boundedContext.order.out.OrderCouponPort;
import com.backend.boundedContext.order.out.OrderRepository;
import com.backend.global.eventPublisher.EventPublisher;
import com.backend.global.exception.DomainException;
import com.backend.global.exception.GlobalErrorCode;
import com.backend.shared.order.event.OrderPaidEvent;
import com.backend.shared.payment.dto.PayCommand;
import com.backend.shared.payment.dto.PayResultDto;
import com.backend.shared.payment.out.PaymentApi;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * 결제를 요청하고 결과를 주문에 반영한다. 결제 API와 재확인 스케줄러가 함께 쓴다.
 * 결제는 트랜잭션 밖에서 요청한다. 결과는 주문이 아직 PAYING이고 멱등키가 같을 때만 반영한다.
 * <ul>
 *     <li>성공: 주문을 PAID로 바꾸고 쿠폰 사용, 장바구니 삭제, 이벤트 발행을 한 트랜잭션에서 처리한다.</li>
 *     <li>실패와 거절: PAYMENT_FAILED로 바꾼다.</li>
 *     <li>결과를 모름(시간 초과, 5xx, 반영 실패): PAYING으로 두고 재확인 스케줄러가 같은 키로 정리한다.</li>
 *     <li>성공했지만 주문에 반영할 수 없음: 결제를 취소하고 ERROR 로그를 남긴다.</li>
 * </ul>
 */
@Slf4j
@Component
public class OrderPaymentSupport {

    // 4xx지만 거절로 볼 수 없는 오류. 같은 키의 다른 요청과 겹쳤을 때 나며, 그 요청은 결제됐을 수 있다
    private static final Set<String> UNCERTAIN_REJECTIONS = Set.of(
            "409-LOCK_CONFLICT", "409-CONCURRENT_UPDATE", "409-DATA_CONFLICT", "429-TOO_MANY_REQUESTS");

    private final OrderRepository orderRepository;
    private final OrderSupport orderSupport;
    private final PaymentApi paymentApi;
    private final EventPublisher eventPublisher;
    private final OrderCouponPort orderCouponPort;
    private final TransactionTemplate transaction;

    public OrderPaymentSupport(OrderRepository orderRepository, OrderSupport orderSupport, PaymentApi paymentApi,
                               EventPublisher eventPublisher, OrderCouponPort orderCouponPort,
                               PlatformTransactionManager transactionManager) {
        this.orderRepository = orderRepository;
        this.orderSupport = orderSupport;
        this.paymentApi = paymentApi;
        this.eventPublisher = eventPublisher;
        this.orderCouponPort = orderCouponPort;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /**
     * 주문 정보로 결제 요청을 만든다. 금액과 만료 시각은 바뀌지 않으므로 재확인 때도 처음과 같은 요청이 된다.
     * 장바구니 쿠폰 할인은 플랫폼이 부담하므로 같은 금액을 지원금으로 보낸다.
     */
    public PayCommand toPayCommand(Order order) {
        return new PayCommand(order.getId(), order.getOrderNumber(), order.getBuyerId(),
                order.getPayAmount(), order.getShippingFee(), order.getCartCouponDiscountAmount(),
                order.getExpiresAt(), order.getPaymentIdempotencyKey());
    }

    /** 첫 결제 요청. 내부 키 인증 실패(503)는 이번 요청이 처리되지 않은 것이므로 거절로 본다. */
    public PaymentOutcome requestAndApply(PayCommand command, LocalDateTime now) {
        return requestAndApply(command, now, false);
    }

    /**
     * 결과를 모르는 주문의 재요청. 내부 키 인증 실패(503)를 결과를 모르는 것으로 본다.
     * 앞선 요청이 결제됐을 수 있어, 실패로 확정하면 돈은 묶인 채 주문만 취소된다.
     */
    public PaymentOutcome recheckAndApply(PayCommand command, LocalDateTime now) {
        return requestAndApply(command, now, true);
    }

    private PaymentOutcome requestAndApply(PayCommand command, LocalDateTime now, boolean recheck) {
        PayResultDto result;
        try {
            result = paymentApi.pay(command);
        } catch (DomainException e) {
            if (recheck && isInternalApiAuthFailed(e)) {
                // 키 설정 오류는 PaymentApiClient가 이미 ERROR로 남겼으므로 주문마다 반복하지 않는다
                log.warn("결제 재확인 요청이 내부 키 인증에서 막혀 주문을 결제 중으로 둡니다: orderId={}, key={}",
                        command.orderId(), command.idempotencyKey());
                return new PaymentOutcome.Unknown();
            }
            if (!isRejected(e)) {
                log.warn("결제 결과를 알 수 없어 주문을 결제 중으로 둡니다: orderId={}, key={}, reason={}",
                        command.orderId(), command.idempotencyKey(), e.getResultCode());
                return new PaymentOutcome.Unknown();
            }
            applyRejection(command, e);
            return new PaymentOutcome.Rejected(e);
        } catch (RuntimeException e) {
            log.warn("결제 결과를 알 수 없어 주문을 결제 중으로 둡니다: orderId={}, key={}",
                    command.orderId(), command.idempotencyKey(), e);
            return new PaymentOutcome.Unknown();
        }

        Order order;
        try {
            order = transaction.execute(status -> apply(command, result, now));
        } catch (RuntimeException e) {
            log.error("결제 결과 반영에 실패해 주문을 결제 중으로 둡니다. 재확인 스케줄러가 다시 반영합니다: orderId={}, key={}, result={}",
                    command.orderId(), command.idempotencyKey(), result.status(), e);
            return new PaymentOutcome.Unknown();
        }

        if (!result.isPaid()) {
            return new PaymentOutcome.Failed(order, result);
        }
        if (!order.isPaidWith(command.idempotencyKey())) {
            compensate(command, order);
            return new PaymentOutcome.NotReflected();
        }
        return new PaymentOutcome.Paid(order, result.paymentId());
    }

    /** 주문을 잠그고 아직 이 키로 결제 중일 때만 결과를 반영한다. */
    private Order apply(PayCommand command, PayResultDto result, LocalDateTime now) {
        Order order = lockOrder(command.orderId());
        if (!order.isPayingWith(command.idempotencyKey())) {
            return order;   // 다른 쪽이 먼저 반영했거나 상태가 바뀌었다
        }

        switch (result.status()) {
            case PAID -> {
                orderCouponPort.useReservedCoupons(order.getId(), now);
                // 이전 버전의 결제 서비스는 결제 시각을 보내지 않으므로 지금 시각을 쓴다
                order.completePayment(result.paidAt() != null ? result.paidAt() : now);
                publishPaidEvent(order);
                removeCartItems(order);
            }
            case FAILED_INSUFFICIENT_BALANCE -> order.failPayment("잔액 부족");
            case FAILED_ORDER_EXPIRED -> order.failPayment("결제 가능 시간 만료");
            default -> throw new IllegalStateException("처리할 수 없는 결제 결과입니다: " + result.status());
        }
        return order;
    }

    /** 거절됐으면 결제되지 않은 것이다. 반영에 실패해도 PAYING으로 남아 재확인 때 다시 반영된다. */
    private void applyRejection(PayCommand command, DomainException rejection) {
        try {
            transaction.executeWithoutResult(status -> {
                Order order = lockOrder(command.orderId());
                if (order.isPayingWith(command.idempotencyKey())) {
                    order.failPayment("결제 요청 거절: " + rejection.getResultCode());
                }
            });
        } catch (RuntimeException e) {
            log.error("결제 거절 반영에 실패해 주문을 결제 중으로 둡니다: orderId={}, key={}",
                    command.orderId(), command.idempotencyKey(), e);
        }
    }

    /** 주문에 반영하지 못한 결제를 취소한다. 그대로 두면 구매자의 돈만 빠진다. 여러 번 취소해도 안전하다. */
    private void compensate(PayCommand command, Order order) {
        log.error("결제는 됐지만 주문에 반영할 수 없어 결제를 취소합니다: orderId={}, key={}, orderStatus={}",
                command.orderId(), command.idempotencyKey(), order.getStatus());
        try {
            paymentApi.cancelPayment(command.idempotencyKey());
        } catch (RuntimeException e) {
            log.error("결제 취소(보상)에 실패했습니다. 수동 확인이 필요합니다: orderId={}, key={}",
                    command.orderId(), command.idempotencyKey(), e);
        }
    }

    /**
     * 결제 서비스가 처리하지 않은 것이 확실한 오류인지.
     * 내부 키 인증 실패도 거절로 본다. 재확인 때의 인증 실패는 이 메서드를 부르기 전에 따로 처리한다.
     */
    private static boolean isRejected(DomainException e) {
        if (isInternalApiAuthFailed(e)) {
            return true;
        }
        int status = e.statusCode();
        return status >= 400 && status < 500 && !UNCERTAIN_REJECTIONS.contains(e.getResultCode());
    }

    private static boolean isInternalApiAuthFailed(DomainException e) {
        return GlobalErrorCode.INTERNAL_API_AUTH_FAILED.resultCode().equals(e.getResultCode());
    }

    private Order lockOrder(Long orderId) {
        return orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new IllegalStateException("결제 중인 주문을 찾을 수 없습니다. orderId=" + orderId));
    }

    /** 배송 서비스가 이 이벤트를 받아 배송을 만든다. */
    private void publishPaidEvent(Order order) {
        eventPublisher.publish(new OrderPaidEvent(
                order.getId(),
                order.getOrderNumber(),
                order.getBuyerId(),
                order.getPaidAt(),
                order.getShippingAddress().toDto(),
                order.getItems().stream()
                        .map(OrderItem::toPaidOrderItemDto)
                        .toList()
        ));
    }

    private void removeCartItems(Order order) {
        List<Long> cartItemIds = order.getItems().stream()
                .map(OrderItem::getCartItemId)
                .filter(Objects::nonNull)
                .toList();

        orderSupport.findCart(order.getBuyerId()).ifPresent(cart -> cart.removeItems(cartItemIds));
    }
}
