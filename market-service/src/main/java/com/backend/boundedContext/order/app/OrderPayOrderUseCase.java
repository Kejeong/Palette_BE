package com.backend.boundedContext.order.app;

import com.backend.boundedContext.order.domain.Order;
import com.backend.boundedContext.order.domain.OrderErrorCode;
import com.backend.boundedContext.order.domain.OrderItem;
import com.backend.boundedContext.order.in.dto.InsufficientBalanceResponse;
import com.backend.boundedContext.order.in.dto.OrderPayResponse;
import com.backend.boundedContext.order.out.OrderCouponPort;
import com.backend.boundedContext.order.out.OrderRepository;
import com.backend.global.exception.DomainException;
import com.backend.shared.member.out.MemberApi;
import com.backend.shared.order.dto.OrderStatus;
import com.backend.shared.payment.dto.PayCommand;
import com.backend.shared.payment.dto.PayResultDto;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * 예치금 결제.
 * 결제는 HTTP라 주문 트랜잭션으로 묶을 수 없어 트랜잭션 두 개로 나눈다.
 * <ol>
 *     <li>주문을 확인하고 PAYING으로 바꿔 커밋한다.</li>
 *     <li>트랜잭션 밖에서 결제를 요청한다.</li>
 *     <li>주문을 다시 잠그고 결과를 반영한다 (OrderPaymentSupport).</li>
 * </ol>
 * 결과를 모르면 PAYING으로 응답하고, 재확인 스케줄러가 나중에 정리한다.
 */
@Component
public class OrderPayOrderUseCase {

    private final OrderRepository orderRepository;
    private final OrderSupport orderSupport;
    private final OrderPaymentSupport orderPaymentSupport;
    private final MemberApi memberApi;
    private final OrderCouponPort orderCouponPort;
    private final TransactionTemplate transaction;

    public OrderPayOrderUseCase(OrderRepository orderRepository, OrderSupport orderSupport,
                                OrderPaymentSupport orderPaymentSupport, MemberApi memberApi,
                                OrderCouponPort orderCouponPort, PlatformTransactionManager transactionManager) {
        this.orderRepository = orderRepository;
        this.orderSupport = orderSupport;
        this.orderPaymentSupport = orderPaymentSupport;
        this.memberApi = memberApi;
        this.orderCouponPort = orderCouponPort;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    public OrderPayResponse pay(Long buyerId, Long orderId) {
        // 탈퇴한 회원도 남은 Access Token으로 요청할 수 있어 먼저 확인한다
        memberApi.checkActiveMember(buyerId);

        LocalDateTime now = LocalDateTime.now();

        PayCommand command = transaction.execute(status -> startPaying(buyerId, orderId, now));
        PaymentOutcome outcome = orderPaymentSupport.requestAndApply(command, now);

        return toResponse(outcome, command, now);
    }

    /** 주문을 PAYING으로 바꾼다. 뒤의 확인에서 실패하면 이 변경도 롤백된다. */
    private PayCommand startPaying(Long buyerId, Long orderId, LocalDateTime now) {
        Order order = orderRepository.findByIdAndBuyerIdForUpdate(orderId, buyerId)
                .orElseThrow(() -> new DomainException(OrderErrorCode.ORDER_NOT_FOUND));

        order.startPaying(newIdempotencyKey(order), now);
        validateSaleable(order.getItems());
        // 쿠폰은 예약한 뒤에도 중지되거나 기간이 끝날 수 있어, 돈이 움직이기 전에 다시 확인한다
        orderCouponPort.validateReservedCouponsUsable(order.getId(), now);

        return orderPaymentSupport.toPayCommand(order);
    }

    /** 결제 완료와 결제 확인 중만 응답하고 나머지는 예외로 알린다. 주문 상태는 이미 커밋됐다. */
    private OrderPayResponse toResponse(PaymentOutcome outcome, PayCommand command, LocalDateTime now) {
        return switch (outcome) {
            case PaymentOutcome.Paid paid -> toPaidResponse(paid.order(), paid.paymentId());
            // 프론트는 "결제 확인 중"으로 보여 주고 주문 상태를 다시 조회한다
            case PaymentOutcome.Unknown ignored -> new OrderPayResponse(command.orderId(), command.orderNumber(),
                    OrderStatus.PAYING, command.amount(), null, null);
            case PaymentOutcome.Failed failed -> throw toFailure(failed.order(), failed.result(), now);
            case PaymentOutcome.NotReflected ignored -> throw new DomainException(OrderErrorCode.ORDER_STATE_INVALID);
            case PaymentOutcome.Rejected rejected -> throw rejected.cause();
        };
    }

    private OrderPayResponse toPaidResponse(Order order, Long paymentId) {
        return new OrderPayResponse(order.getId(), order.getOrderNumber(), order.getStatus(),
                order.getPayAmount(), order.getPaidAt(), paymentId);
    }

    private RuntimeException toFailure(Order order, PayResultDto result, LocalDateTime now) {
        return switch (result.status()) {
            case FAILED_INSUFFICIENT_BALANCE -> new DomainException(OrderErrorCode.INSUFFICIENT_BALANCE,
                    new InsufficientBalanceResponse(result.shortage(), result.chargeAmount(), order.remainingPaymentSeconds(now)));
            case FAILED_ORDER_EXPIRED -> new DomainException(OrderErrorCode.ORDER_EXPIRED);
            case PAID -> new IllegalStateException("결제 실패가 아닌 결과입니다: " + result.status());
        };
    }

    private void validateSaleable(List<OrderItem> items) {
        orderSupport.getSaleableOptions(items.stream().map(OrderItem::getOptionId).toList());
    }

    /** 결제 시도마다 새로 만든다. 같은 키로 다시 요청하면 결제 서비스가 처음 결과를 돌려준다. */
    private String newIdempotencyKey(Order order) {
        return "ORDER-" + order.getId() + "-PAY-" + UUID.randomUUID();
    }
}
