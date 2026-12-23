package com.backend.boundedContext.order.app;

import com.backend.boundedContext.order.OrderFixtures;
import com.backend.boundedContext.order.domain.Order;
import com.backend.boundedContext.order.domain.OrderItemSpec;
import com.backend.boundedContext.order.out.OrderCouponPort;
import com.backend.boundedContext.order.out.OrderRepository;
import com.backend.global.eventPublisher.EventPublisher;
import com.backend.global.exception.DomainException;
import com.backend.global.exception.GlobalErrorCode;
import com.backend.shared.order.dto.OrderCancelType;
import com.backend.shared.order.dto.OrderStatus;
import com.backend.shared.payment.dto.PayCommand;
import com.backend.shared.payment.dto.PayResultDto;
import com.backend.shared.payment.dto.PayResultStatus;
import com.backend.shared.payment.out.PaymentApi;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * 결과 반영 조건(PAYING + 같은 키)과 보상(결제 취소)
 */
@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
class OrderPaymentSupportTest {

    private static final Long ORDER_ID = 500L;
    private static final String KEY = "ORDER-500-PAY-first";
    private static final PayResultDto PAID = new PayResultDto(77L, PayResultStatus.PAID, 0, 0);

    @Mock OrderRepository orderRepository;
    @Mock OrderSupport orderSupport;
    @Mock PaymentApi paymentApi;
    @Mock EventPublisher eventPublisher;
    @Mock OrderCouponPort orderCouponPort;
    @Mock PlatformTransactionManager transactionManager;

    private OrderPaymentSupport support() {
        return new OrderPaymentSupport(orderRepository, orderSupport, paymentApi, eventPublisher, orderCouponPort, transactionManager);
    }

    private Order payingOrder(String key) {
        Order order = OrderFixtures.order(3L, List.of(
                new OrderItemSpec(1L, 10L, 100L, 2L, "립스틱", "기본", "상점", 10_000, 2)), LocalDateTime.now(), 15);
        ReflectionTestUtils.setField(order, "id", ORDER_ID);
        order.startPaying(key, LocalDateTime.now());
        lenient().when(orderRepository.findByIdForUpdate(ORDER_ID)).thenReturn(Optional.of(order));
        return order;
    }

    @Test
    @DisplayName("재확인 PayCommand는 주문에 저장한 키와 금액으로 만든다 (처음 요청과 같은 내용)")
    void toPayCommand_sameContent() {
        Order order = payingOrder(KEY);

        PayCommand command = support().toPayCommand(order);

        assertThat(command).isEqualTo(new PayCommand(ORDER_ID, order.getOrderNumber(), 3L, 20_000, 0, 0,
                order.getExpiresAt(), KEY));
    }

    @Test
    @DisplayName("다른 쪽이 먼저 PAID로 반영했으면(같은 키) 다시 반영하지 않고 결제 취소도 하지 않는다")
    void alreadyPaidWithSameKey_noop() {
        Order order = payingOrder(KEY);
        order.completePayment(LocalDateTime.now());
        given(paymentApi.pay(any())).willReturn(PAID);

        PaymentOutcome outcome = support().requestAndApply(support().toPayCommand(order), LocalDateTime.now());

        assertThat(outcome).isEqualTo(new PaymentOutcome.Paid(order, 77L));
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PAID);
        verifyNoInteractions(orderCouponPort, eventPublisher);
        verify(paymentApi, never()).cancelPayment(any());
    }

    @Test
    @DisplayName("PAID인데 주문이 이 키로 결제 중도 결제 완료도 아니면(예외 상태) 결제를 취소(보상)한다")
    void paidButOrderNotPaying_compensates() {
        Order order = payingOrder(KEY);
        PayCommand command = support().toPayCommand(order);
        // 예외 상태를 만든다: 결제 중이 아닌 상태(CANCELED)로 바뀐 주문
        ReflectionTestUtils.setField(order, "status", OrderStatus.CREATED);
        order.cancel(OrderCancelType.USER, "테스트", LocalDateTime.now());
        given(paymentApi.pay(any())).willReturn(PAID);

        PaymentOutcome outcome = support().requestAndApply(command, LocalDateTime.now());

        assertThat(outcome).isEqualTo(new PaymentOutcome.NotReflected());
        verify(paymentApi).cancelPayment(KEY);
        verifyNoInteractions(orderCouponPort, eventPublisher);
    }

    @Test
    @DisplayName("주문이 다른 키로 결제 중이면 이 키의 PAID 결과는 반영하지 않고 결제를 취소한다")
    void paidWithOtherKey_compensates() {
        Order order = payingOrder("ORDER-500-PAY-second");
        PayCommand oldCommand = new PayCommand(ORDER_ID, order.getOrderNumber(), 3L, 20_000, 0, 0, order.getExpiresAt(), KEY);
        given(paymentApi.pay(any())).willReturn(PAID);

        PaymentOutcome outcome = support().requestAndApply(oldCommand, LocalDateTime.now());

        assertThat(outcome).isEqualTo(new PaymentOutcome.NotReflected());
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PAYING);
        verify(paymentApi).cancelPayment(KEY);
    }

    @Test
    @DisplayName("FAILED_* 결과는 결제 취소를 부르지 않는다")
    void failed_noCompensation() {
        Order order = payingOrder(KEY);
        PayResultDto expired = new PayResultDto(null, PayResultStatus.FAILED_ORDER_EXPIRED, 0, 0);
        given(paymentApi.pay(any())).willReturn(expired);

        PaymentOutcome outcome = support().requestAndApply(support().toPayCommand(order), LocalDateTime.now());

        assertThat(outcome).isEqualTo(new PaymentOutcome.Failed(order, expired));
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PAYMENT_FAILED);
        verify(paymentApi, never()).cancelPayment(any());
    }

    @Test
    @DisplayName("결제 취소(보상)에 실패해도 예외 없이 NotReflected로 알리고 ERROR 로그를 남긴다")
    void compensationFails_notReflected(CapturedOutput output) {
        Order order = payingOrder("ORDER-500-PAY-second");
        PayCommand oldCommand = new PayCommand(ORDER_ID, order.getOrderNumber(), 3L, 20_000, 0, 0, order.getExpiresAt(), KEY);
        given(paymentApi.pay(any())).willReturn(PAID);
        willThrow(new IllegalStateException("payment 응답 없음")).given(paymentApi).cancelPayment(KEY);

        PaymentOutcome outcome = support().requestAndApply(oldCommand, LocalDateTime.now());

        assertThat(outcome).isEqualTo(new PaymentOutcome.NotReflected());
        assertThat(output).contains("결제 취소(보상)에 실패했습니다");
    }

    @Test
    @DisplayName("첫 결제 요청: 내부 키 인증 실패(503-INTERNAL_API_AUTH_FAILED)는 결제가 없었으므로 PAYMENT_FAILED + 503을 담은 Rejected")
    void firstRequest_authFailed_paymentFailed() {
        Order order = payingOrder(KEY);
        DomainException authFailed = new DomainException(GlobalErrorCode.INTERNAL_API_AUTH_FAILED);
        given(paymentApi.pay(any())).willThrow(authFailed);

        PaymentOutcome outcome = support().requestAndApply(support().toPayCommand(order), LocalDateTime.now());

        assertThat(outcome).isEqualTo(new PaymentOutcome.Rejected(authFailed));
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PAYMENT_FAILED);
    }

    @Test
    @DisplayName("재확인: 내부 키 인증 실패(503-INTERNAL_API_AUTH_FAILED)는 결과 불명. PAYING 유지, Unknown, WARN 로그")
    void recheck_authFailed_unknown(CapturedOutput output) {
        Order order = payingOrder(KEY);
        given(paymentApi.pay(any())).willThrow(new DomainException(GlobalErrorCode.INTERNAL_API_AUTH_FAILED));

        PaymentOutcome outcome = support().recheckAndApply(support().toPayCommand(order), LocalDateTime.now());

        assertThat(outcome).isEqualTo(new PaymentOutcome.Unknown());
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PAYING);
        verifyNoInteractions(orderCouponPort, eventPublisher);
        assertThat(output).contains("WARN").contains("결제 재확인 요청이 내부 키 인증에서 막혀 주문을 결제 중으로 둡니다")
                .doesNotContain("ERROR");
    }

    @Test
    @DisplayName("재확인: 다른 4xx 거절(404-WALLET_NOT_FOUND)은 지금처럼 PAYMENT_FAILED + 같은 오류를 담은 Rejected")
    void recheck_otherRejection_paymentFailed() {
        Order order = payingOrder(KEY);
        DomainException walletNotFound = new DomainException("404-WALLET_NOT_FOUND", "지갑을 찾을 수 없습니다.", null);
        given(paymentApi.pay(any())).willThrow(walletNotFound);

        PaymentOutcome outcome = support().recheckAndApply(support().toPayCommand(order), LocalDateTime.now());

        assertThat(outcome).isEqualTo(new PaymentOutcome.Rejected(walletNotFound));
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PAYMENT_FAILED);
    }

    @Test
    @DisplayName("재확인: PAID 결과는 첫 요청과 같이 PAID로 반영한다")
    void recheck_paid_applied() {
        Order order = payingOrder(KEY);
        given(paymentApi.pay(any())).willReturn(PAID);

        PaymentOutcome outcome = support().recheckAndApply(support().toPayCommand(order), LocalDateTime.now());

        assertThat(outcome).isEqualTo(new PaymentOutcome.Paid(order, 77L));
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PAID);
    }
}
