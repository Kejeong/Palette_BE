package com.backend.boundedContext.order.app;

import com.backend.boundedContext.order.domain.Order;
import com.backend.boundedContext.order.domain.OrderErrorCode;
import com.backend.boundedContext.order.domain.OrderItem;
import com.backend.boundedContext.order.domain.OrderReturn;
import com.backend.boundedContext.order.in.dto.OrderDeliveryResponse;
import com.backend.boundedContext.order.in.dto.OrderDetailResponse;
import com.backend.boundedContext.order.in.dto.OrderItemResponse;
import com.backend.boundedContext.order.in.dto.OrderPaymentResponse;
import com.backend.boundedContext.order.in.dto.RefundStatus;
import com.backend.boundedContext.order.in.dto.ShippingAddressResponse;
import com.backend.boundedContext.order.out.OrderRepository;
import com.backend.global.exception.DomainException;
import com.backend.shared.delivery.out.DeliveryApi;
import com.backend.shared.order.dto.OrderStatus;
import com.backend.shared.payment.dto.PaymentAttemptStatus;
import com.backend.shared.payment.out.PaymentApi;
import com.backend.shared.product.dto.OptionSnapshotDto;
import com.backend.shared.product.out.ProductApi;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 주문 상세.
 * 주문은 읽기 전용 트랜잭션에서 읽고, 결제와 배송 정보는 트랜잭션 밖에서 HTTP로 조회한다. 응답을 기다리는 동안 DB 커넥션을 잡지 않기 위해서다.
 * 결제나 배송 서비스가 응답하지 못해도 주문 상세는 보여 주고, 조회하지 못했다고 표시한다.
 */
@Slf4j
@Component
public class OrderGetOrderDetailUseCase {

    // 배송이 있을 수 있는 상태. 나머지 상태에서는 배송 서비스를 부르지 않는다
    private static final Set<OrderStatus> DELIVERY_STATUSES = Set.of(
            OrderStatus.PAID, OrderStatus.CONFIRMED, OrderStatus.RETURN_REQUESTED, OrderStatus.RETURNED);
    private final OrderRepository orderRepository;
    private final PaymentApi paymentApi;
    private final DeliveryApi deliveryApi;
    private final ProductApi productApi;
    private final TransactionTemplate readOnlyTransaction;

    public OrderGetOrderDetailUseCase(OrderRepository orderRepository, PaymentApi paymentApi, DeliveryApi deliveryApi,
                                      ProductApi productApi, PlatformTransactionManager transactionManager) {
        this.orderRepository = orderRepository;
        this.paymentApi = paymentApi;
        this.deliveryApi = deliveryApi;
        this.productApi = productApi;
        this.readOnlyTransaction = new TransactionTemplate(transactionManager);
        this.readOnlyTransaction.setReadOnly(true);
    }

    public OrderDetailResponse getOrderDetail(Long buyerId, Long orderId) {
        LocalDateTime now = LocalDateTime.now();
        // 트랜잭션 밖에서는 지연 로딩을 할 수 없으므로 필요한 값을 여기서 모두 꺼낸다
        OrderDetailResponse base = readOnlyTransaction.execute(status -> {
            Order order = orderRepository.findWithItemsByIdAndBuyerId(orderId, buyerId)
                    .orElseThrow(() -> new DomainException(OrderErrorCode.ORDER_NOT_FOUND));
            return toDetail(order, now, getThumbnailUrls(order));
        });

        PaymentsResult payments = getPayments(base.orderId());
        return withRemote(base, payments, getDelivery(base));
    }

    /** @param unavailable 결제 서비스가 응답하지 못했으면 true */
    private record PaymentsResult(List<OrderPaymentResponse> payments, boolean unavailable) {
    }

    private PaymentsResult getPayments(Long orderId) {
        try {
            return new PaymentsResult(paymentApi.getPaymentAttempts(orderId).stream()
                    .map(OrderPaymentResponse::from)
                    .toList(), false);
        } catch (DomainException e) {
            log.warn("결제 내역 조회에 실패해 주문 상세를 결제 내역 없이 응답합니다: orderId={}, reason={}", orderId, e.getMessage());
            return new PaymentsResult(List.of(), true);
        }
    }

    /** @param unavailable 배송 서비스가 응답하지 못했으면 true */
    private record DeliveryResult(OrderDeliveryResponse delivery, boolean unavailable) {
        static final DeliveryResult NONE = new DeliveryResult(null, false);
    }

    private DeliveryResult getDelivery(OrderDetailResponse base) {
        if (!DELIVERY_STATUSES.contains(base.status())) {
            return DeliveryResult.NONE;
        }
        try {
            return deliveryApi.findByOrderId(base.orderId())
                    .map(OrderDeliveryResponse::from)
                    .map(delivery -> new DeliveryResult(delivery, false))
                    .orElse(DeliveryResult.NONE);   // 결제 직후라 아직 배송이 만들어지지 않았다
        } catch (DomainException e) {
            log.warn("배송 정보 조회에 실패해 주문 상세를 배송 정보 없이 응답합니다: orderId={}, reason={}", base.orderId(), e.getMessage());
            return new DeliveryResult(null, true);
        }
    }

    /** 옵션별 현재 대표 이미지. 같은 서비스의 DB를 읽으므로 실패하면 주문 상세도 실패한다. */
    private Map<Long, String> getThumbnailUrls(Order order) {
        List<Long> optionIds = order.getItems().stream().map(OrderItem::getOptionId).distinct().toList();
        Map<Long, String> thumbnails = new HashMap<>();
        for (OptionSnapshotDto option : productApi.getOptions(optionIds)) {
            thumbnails.put(option.optionId(), option.thumbnailUrl());
        }
        return thumbnails;
    }

    /** 주문 DB의 값만 담는다. 결제·배송 정보는 비워 두고 withRemote가 채운다. */
    private OrderDetailResponse toDetail(Order order, LocalDateTime now, Map<Long, String> thumbnails) {
        OrderReturn orderReturn = order.getOrderReturn();
        return new OrderDetailResponse(
                order.getId(),
                order.getOrderNumber(),
                order.getStatus(),
                order.getTotalPrice(),
                order.getCreatedAt(),
                order.getExpiresAt(),
                order.remainingPaymentSeconds(now),
                order.getPaidAt(),
                order.getCanceledAt(),
                order.getConfirmedAt(),
                order.getItems().stream().map(item -> toItem(item, thumbnails.get(item.getOptionId()))).toList(),
                List.of(),
                ShippingAddressResponse.from(order.getShippingAddress()),
                order.getDeliveredAt(),
                null,
                false,
                order.getProductDiscountAmount(),
                order.getCartCouponDiscountAmount(),
                order.getPayAmount(),
                order.getShippingFee(),
                false,
                orderReturn.getRequestedAt(),
                orderReturn.getReasonCode(),
                orderReturn.getReason(),
                orderReturn.getRejectedAt(),
                orderReturn.getRejectReason(),
                orderReturn.getReturnedAt(),
                RefundStatus.NONE
        );
    }

    private OrderDetailResponse withRemote(OrderDetailResponse base, PaymentsResult payments, DeliveryResult delivery) {
        return new OrderDetailResponse(
                base.orderId(),
                base.orderNumber(),
                base.status(),
                base.totalPrice(),
                base.orderedAt(),
                base.expiresAt(),
                base.remainingSeconds(),
                base.paidAt(),
                base.canceledAt(),
                base.confirmedAt(),
                base.items(),
                payments.payments(),
                base.shippingAddress(),
                base.deliveredAt(),
                delivery.delivery(),
                delivery.unavailable(),
                base.productDiscountAmount(),
                base.cartCouponDiscountAmount(),
                base.payAmount(),
                base.shippingFee(),
                payments.unavailable(),
                base.returnRequestedAt(),
                base.returnReasonCode(),
                base.returnReason(),
                base.returnRejectedAt(),
                base.returnRejectReason(),
                base.returnedAt(),
                refundStatus(base.status(), payments)
        );
    }

    /** 환불 상태는 주문에 저장된 값이 아니라 조회한 결제 내역으로 정한다. */
    private RefundStatus refundStatus(OrderStatus status, PaymentsResult payments) {
        if (status != OrderStatus.RETURNED) {
            return RefundStatus.NONE;
        }
        if (payments.unavailable()) {
            return RefundStatus.UNKNOWN;
        }
        boolean refunded = payments.payments().stream()
                .anyMatch(payment -> payment.status() == PaymentAttemptStatus.REFUNDED);
        return refunded ? RefundStatus.COMPLETED : RefundStatus.PENDING;
    }

    private OrderItemResponse toItem(OrderItem item, String thumbnailUrl) {
        return new OrderItemResponse(
                item.getId(),
                item.getProductId(),
                item.getOptionId(),
                item.getProductName(),
                item.getOptionName(),
                item.getSellerName(),
                item.getUnitPrice(),
                item.getQuantity(),
                item.getLineAmount(),
                item.getDiscountAmount(),
                item.getListUnitPrice(),
                item.getDiscountRate(),
                thumbnailUrl
        );
    }
}