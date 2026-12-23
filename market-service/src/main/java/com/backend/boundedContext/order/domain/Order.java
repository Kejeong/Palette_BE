package com.backend.boundedContext.order.domain;

import com.backend.shared.order.dto.ReturnReasonCode;
import com.backend.global.exception.DomainException;
import com.backend.global.jpa.entity.BaseIdAndTime;
import com.backend.shared.order.dto.ConfirmType;
import com.backend.shared.order.dto.OrderCancelType;
import com.backend.shared.order.dto.OrderStatus;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.BatchSize;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * 주문서
 */
@Entity
@Table(name = "market_order",
        indexes = {
                @Index(name = "idx_market_order_buyer", columnList = "buyer_id, created_at"),
                @Index(name = "idx_market_order_status_paying", columnList = "status, paying_started_at")
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Order extends BaseIdAndTime {
    // 주문번호
    private static final String ORDER_NUMBER_PREFIX = "ORD-";
    // 결제 대기 상태: 결제·취소·만료·판매 중지 취소 대상. 결제 중(PAYING)은 결과를 기다리므로 넣지 않는다
    public static final List<OrderStatus> PAYMENT_PENDING_STATUSES = List.of(OrderStatus.CREATED, OrderStatus.PAYMENT_FAILED);
    // 결제가 끝나지 않은 상태 (결제 대기 + 결제 중): 장바구니 "결제 대기 주문의 옵션"과 주문 생성 중복 검사
    public static final List<OrderStatus> PAYMENT_UNFINISHED_STATUSES = List.of(
            OrderStatus.CREATED, OrderStatus.PAYING, OrderStatus.PAYMENT_FAILED);
    // 진행 중 주문 상태 (회원 탈퇴 검사, 판매자 진행 중 판매)
    public static final List<OrderStatus> ACTIVE_STATUSES = List.of(
            OrderStatus.CREATED, OrderStatus.PAYING, OrderStatus.PAYMENT_FAILED, OrderStatus.PAID, OrderStatus.RETURN_REQUESTED);

    @Column(nullable = false, unique = true, length = 40)
    private String orderNumber;

    @Column(nullable = false)
    private Long buyerId;

    // 주문 생성 멱등 키 (키 없이 만든 주문은 null)
    @Column(length = 64)
    private String idempotencyKey;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private OrderStatus status;

    // 금액 (상품 금액 합계, 쿠폰 할인, 배송비, 결제 금액)
    @Embedded
    private OrderAmounts amounts;

    @Column(nullable = false)
    private LocalDateTime expiresAt;

    // 마지막 결제 시도의 멱등키. 결과는 PAYING이고 이 키가 같을 때만 반영한다 (재확인 스케줄러가 같은 키로 결제를 다시 부름)
    @Column(length = 64)
    private String paymentIdempotencyKey;

    // PAYING이 된 시각 (재확인 스케줄러 대상 기준)
    private LocalDateTime payingStartedAt;

    private LocalDateTime paidAt;

    private LocalDateTime canceledAt;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private OrderCancelType cancelType;

    private LocalDateTime confirmedAt;

    @Enumerated(EnumType.STRING)
    @Column(length = 20)
    private ConfirmType confirmType;

    // 반품을 요청하지 않은 주문은 모든 컬럼이 null이라, DB에서 읽으면 이 필드도 null이다
    @Embedded
    private OrderReturn orderReturn;

    // 배송지 스냅샷
    @Embedded
    private ShippingAddress shippingAddress;

    // 배송 완료 시각
    private LocalDateTime deliveredAt;

    @Version
    private Long version;

    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id asc")
    @BatchSize(size = 100)
    private List<OrderItem> items = new ArrayList<>();

    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id asc")
    private List<OrderStatusHistory> statusHistories = new ArrayList<>();

    // 주문생성. idempotencyKey는 키 없이 만든 주문이면 null, 배송지는 필수
    public static Order create(Long buyerId, String idempotencyKey, List<OrderItemSpec> specs, ShippingAddress shippingAddress,
                               LocalDateTime now, int expireMinutes) {
        if (specs == null || specs.isEmpty()) {
            throw new DomainException(OrderErrorCode.ORDER_ITEM_EMPTY);
        }
        validateNoDuplicateOption(specs);
        if (shippingAddress == null) {
            throw new IllegalArgumentException("배송지가 없습니다. buyerId=" + buyerId);   // 요청 검증(@NotNull)이 먼저 막는다
        }

        Order order = new Order();
        order.orderNumber = generateOrderNumber(now);
        order.buyerId = buyerId;
        order.idempotencyKey = idempotencyKey;
        order.shippingAddress = shippingAddress;
        order.changeStatus(OrderStatus.CREATED, null);
        order.expiresAt = now.plusMinutes(expireMinutes);

        specs.forEach(spec -> order.items.add(OrderItem.create(order, spec)));
        // 할인·배송비는 applyProductCouponDiscount, applyShippingFee, applyCartCouponDiscount로 반영
        order.amounts = OrderAmounts.of(order.items.stream()
                .mapToLong(OrderItem::getLineAmount)
                .sum());

        return order;
    }

    /**
     * 상품 쿠폰 할인을 항목에 붙인다 (주문 생성 때, 쿠폰을 예약한 뒤). 결제 금액도 다시 계산한다.
     * 한 주문에 상품 쿠폰은 1개라 보통 한 번만 부른다.
     */
    public void applyProductCouponDiscount(Long orderItemId, long discountAmount) {
        OrderItem item = items.stream()
                .filter(it -> Objects.equals(it.getId(), orderItemId))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("주문에 없는 항목입니다. orderItemId=" + orderItemId));

        item.applyCouponDiscount(discountAmount);
        this.amounts = amounts.withProductDiscount(items.stream().mapToLong(OrderItem::getDiscountAmount).sum());
    }

    /**
     * 장바구니 쿠폰 할인을 반영한다 (주문 생성 때, 상품 쿠폰 다음). 할인은 할인 후 상품 금액보다 작아야 한다.
     */
    public void applyCartCouponDiscount(long cartCouponDiscountAmount) {
        this.amounts = amounts.withCartCouponDiscount(cartCouponDiscountAmount);
    }

    /**
     * 배송비를 반영한다 (주문 생성 때, 상품 쿠폰 할인 다음). 배송비는 OrderPolicy.shippingFeeFor(getProductSubtotal())로 정한다.
     */
    public void applyShippingFee(long shippingFee) {
        this.amounts = amounts.withShippingFee(shippingFee);
    }

    public long getTotalPrice() {
        return amounts.getTotalPrice();
    }

    public long getProductDiscountAmount() {
        return amounts.getProductDiscountAmount();
    }

    public long getCartCouponDiscountAmount() {
        return amounts.getCartCouponDiscountAmount();
    }

    public long getShippingFee() {
        return amounts.getShippingFee();
    }

    public long getPayAmount() {
        return amounts.getPayAmount();
    }

    // 상품 쿠폰 할인 후 상품 금액 합계 (장바구니 쿠폰 최소 주문 금액과 배송비의 기준)
    public long getProductSubtotal() {
        return amounts.getProductSubtotal();
    }

    // 배송비를 뺀 결제 금액 (쿠폰 할인 후). 주문 생성 때 장바구니의 예상 금액(expectedTotalPrice)과 비교하는 값
    public long getPayAmountBeforeShipping() {
        return amounts.getPayAmountBeforeShipping();
    }

    // 결제 대기 상태 확인
    public boolean isPaymentPending() {
        return PAYMENT_PENDING_STATUSES.contains(status);
    }

    // 주문 상태가 변경이 될 때마다 이력을 만듬
    private void changeStatus(OrderStatus orderStatus, String reason) {
        statusHistories.add(OrderStatusHistory.of(this, this.status, orderStatus, reason));
        this.status = orderStatus;
    }

    // 한 주문에 같은 옵션은 하나만
    private static void validateNoDuplicateOption(List<OrderItemSpec> specs) {
        Set<Long> optionIds = new HashSet<>();

        for (OrderItemSpec spec : specs) {
            if (!optionIds.add(spec.optionId())) {
                throw new DomainException(OrderErrorCode.ORDER_OPTION_DUPLICATED);
            }
        }
    }

    // 주문번호 생성 ORD-yyyyMMdd-XXXXXXXX
    private static String generateOrderNumber(LocalDateTime now) {
        String random = UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
        return ORDER_NUMBER_PREFIX + now.format(DateTimeFormatter.BASIC_ISO_DATE) + "-" + random;
    }

    // 결제 가능 남은 시간(초)- 결제 대기가 아니거나 만료됐으면 0
    public long remainingPaymentSeconds(LocalDateTime now) {
        if (!isPaymentPending() || !now.isBefore(expiresAt)) {
            return 0;
        }
        return Duration.between(now, expiresAt).getSeconds();
    }

    /**
     * 결제 시작: 결제 대기(CREATED·PAYMENT_FAILED)이고 만료 전인 주문을 PAYING으로 바꾸고 이번 시도의 멱등키·시작 시각을 기록한다.
     * 결제 중이면 409-PAYMENT_IN_PROGRESS, 다른 상태면 409-ORDER_STATE_INVALID, 만료됐으면 409-ORDER_EXPIRED
     */
    public void startPaying(String paymentIdempotencyKey, LocalDateTime now) {
        if (status == OrderStatus.PAYING) {
            throw new DomainException(OrderErrorCode.PAYMENT_IN_PROGRESS);
        }
        if (!isPaymentPending()) {
            throw new DomainException(OrderErrorCode.ORDER_STATE_INVALID);
        }
        if (!now.isBefore(expiresAt)) {
            throw new DomainException(OrderErrorCode.ORDER_EXPIRED);
        }

        this.paymentIdempotencyKey = paymentIdempotencyKey;
        this.payingStartedAt = now;
        changeStatus(OrderStatus.PAYING, null);
    }

    // 이 멱등키로 결제 중인지 (결과 반영 조건). 결제 요청 결과와 재확인 스케줄러가 겹쳐도 한 번만 반영한다
    public boolean isPayingWith(String paymentIdempotencyKey) {
        return status == OrderStatus.PAYING && Objects.equals(this.paymentIdempotencyKey, paymentIdempotencyKey);
    }

    // 이 멱등키의 결제로 PAID가 됐는지 (결과가 이미 반영됨)
    public boolean isPaidWith(String paymentIdempotencyKey) {
        return status == OrderStatus.PAID && Objects.equals(this.paymentIdempotencyKey, paymentIdempotencyKey);
    }

    /**
     * 결제 성공 반영: PAYING → PAID.
     * 만료 시각은 보지 않는다. 결제 서비스가 PAID로 응답했으면 만료 전 결제로 판단한 것이므로, 반영이 만료 시각 뒤여도 PAID로 둔다
     */
    public void completePayment(LocalDateTime now) {
        requirePaying();
        this.paidAt = now;
        changeStatus(OrderStatus.PAID, null);   // 주문이력도 함께 쌓임
    }

    // 결제 실패 반영 (잔액 부족·주문 만료): PAYING → PAYMENT_FAILED. 다시 결제하거나, 만료되면 만료 스케줄러가 취소한다
    public void failPayment(String reason) {
        requirePaying();
        changeStatus(OrderStatus.PAYMENT_FAILED, reason);
    }

    private void requirePaying() {
        if (status != OrderStatus.PAYING) {
            throw new IllegalStateException("결제 중인 주문만 결제 결과를 반영할 수 있습니다. orderId=" + getId() + ", status=" + status);
        }
    }

    // 결제 시작과 성공 반영을 한 번에 (테스트 준비용: 결제 완료 주문 만들기)
    public void pay(LocalDateTime now) {
        startPaying("ORDER-" + getId() + "-PAY-" + UUID.randomUUID(), now);
        completePayment(now);
    }

    // 주문 취소
    public void cancel(OrderCancelType cancelType, String reason, LocalDateTime now) {
        if (status == OrderStatus.PAYING) {
            throw new DomainException(OrderErrorCode.PAYMENT_IN_PROGRESS);
        }
        if (!isPaymentPending()) {
            throw new DomainException(OrderErrorCode.ORDER_NOT_CANCELABLE);
        }

        this.canceledAt = now;
        this.cancelType = cancelType;
        changeStatus(OrderStatus.CANCELED, reason);   // 주문이력도 함께 쌓임
    }

    // 구매 확정 - 결제 완료 주문만, 배송 완료 뒤에만 가능
    public void confirm(ConfirmType confirmType, LocalDateTime now) {
        if (status != OrderStatus.PAID) {
            throw new DomainException(OrderErrorCode.ORDER_NOT_CONFIRMABLE);
        }
        if (deliveredAt == null) {
            throw new DomainException(OrderErrorCode.ORDER_NOT_DELIVERED);
        }

        this.confirmedAt = now;
        this.confirmType = confirmType;
        changeStatus(OrderStatus.CONFIRMED, null);   // 주문이력도 함께 쌓임
    }

    /** 반품을 요청하지 않은 주문이면 null 대신 모든 값이 null인 객체를 돌려준다. */
    public OrderReturn getOrderReturn() {
        return orderReturn == null ? OrderReturn.NONE : orderReturn;
    }

    /**
     * 반품을 요청한다.
     * 기한은 구매 확정 전까지다. 자동 확정일이 지났어도 아직 확정되지 않았으면 받는다.
     */
    public void requestReturn(ReturnReasonCode reasonCode, String reason, LocalDateTime now) {
        if (getOrderReturn().isRequested()) {
            throw new DomainException(OrderErrorCode.RETURN_ALREADY_REQUESTED);
        }
        if (status != OrderStatus.PAID) {
            throw new DomainException(OrderErrorCode.ORDER_STATE_INVALID);
        }
        if (deliveredAt == null) {
            throw new DomainException(OrderErrorCode.ORDER_NOT_DELIVERED);
        }

        this.orderReturn = OrderReturn.request(reasonCode, reason, now);
        changeStatus(OrderStatus.RETURN_REQUESTED, reasonCode.name());   // 이력 사유에는 코드만 남긴다
    }

    /**
     * 반품을 승인한다. 모든 주문 항목의 재고 복원 여부를 한 번씩 정해야 한다.
     * 실제 재고 복원은 UseCase가 한다. 쿠폰은 정책상 돌려주지 않는다.
     */
    public void approveReturn(List<ReturnItemDecision> decisions, LocalDateTime now) {
        requireReturnRequested();
        decideRestoreStock(decisions);

        this.orderReturn = orderReturn.approve(now);
        changeStatus(OrderStatus.RETURNED, null);
    }

    private void decideRestoreStock(List<ReturnItemDecision> decisions) {
        Map<Long, Boolean> restoreByItemId = new HashMap<>();
        for (ReturnItemDecision decision : decisions) {
            if (restoreByItemId.put(decision.orderItemId(), decision.restoreStock()) != null) {
                throw new DomainException(OrderErrorCode.RETURN_ITEMS_MISMATCH);   // 같은 항목 두 번
            }
        }
        Set<Long> itemIds = new HashSet<>();
        items.forEach(item -> itemIds.add(item.getId()));
        if (!restoreByItemId.keySet().equals(itemIds)) {
            throw new DomainException(OrderErrorCode.RETURN_ITEMS_MISMATCH);       // 누락·다른 주문의 항목
        }

        items.forEach(item -> item.decideRestoreStock(restoreByItemId.get(item.getId())));
    }

    /** 반품을 거절한다. 결제 완료 상태로 돌아가며 자동 확정 기준일은 늘어나지 않는다. */
    public void rejectReturn(String reason, LocalDateTime now) {
        requireReturnRequested();

        this.orderReturn = orderReturn.reject(reason, now);
        changeStatus(OrderStatus.PAID, reason);
    }

    // 이미 승인·거절된 주문도 여기서 막힌다
    private void requireReturnRequested() {
        if (status != OrderStatus.RETURN_REQUESTED) {
            throw new DomainException(OrderErrorCode.ORDER_STATE_INVALID);
        }
    }

    public boolean isRefundPending() {
        return getOrderReturn().isRefundPending();
    }

    /** 환불 완료를 기록한다. 환불 대기 중이 아니면 기록하지 않고 false를 돌려준다. */
    public boolean markRefunded(LocalDateTime refundedAt) {
        if (!isRefundPending()) {
            return false;
        }
        this.orderReturn = orderReturn.refund(refundedAt);
        return true;
    }

    /** 환불 지연 알림을 보냈다고 기록한다. 환불 대기 중이 아니거나 이미 알렸으면 false를 돌려준다. */
    public boolean markRefundAlerted(LocalDateTime alertedAt) {
        if (!isRefundPending() || orderReturn.getRefundAlertedAt() != null) {
            return false;
        }
        this.orderReturn = orderReturn.alertRefundDelay(alertedAt);
        return true;
    }

    // 자동 구매 확정 대상 여부 - 결제 완료 상태이고 배송 완료 후 autoConfirmDays일이 지난 대상
    public boolean isAutoConfirmable(LocalDateTime now, int autoConfirmDays) {
        return status == OrderStatus.PAID
                && deliveredAt != null
                && !now.isBefore(deliveredAt.plusDays(autoConfirmDays));
    }

    // 배송 완료 기록 (DeliveryCompletedEvent 컨슈머). 같은 배송 완료가 두 번 와도 처음 값을 유지한다
    // 상태와 관계없이 기록한다: 이미 확정된 주문이어도 배송 완료 사실은 남긴다
    public void markDelivered(LocalDateTime deliveredAt) {
        if (this.deliveredAt == null) {
            this.deliveredAt = deliveredAt;
        }
    }

    // 결제 만료 처리 대상 여부 - 결제 대기 상태이고 만료 시각이 지난 대상
    public boolean isExpirable(LocalDateTime now, int graceMinutes) {
        return isPaymentPending()
                && !now.isBefore(expiresAt.plusMinutes(graceMinutes));
    }
}
