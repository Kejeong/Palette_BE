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

/** 주문. 상태는 항상 changeStatus로 바꿔 이력을 함께 남긴다. */
@Entity
@Table(name = "market_order",
        indexes = {
                @Index(name = "idx_market_order_buyer", columnList = "buyer_id, created_at"),
                @Index(name = "idx_market_order_status_paying", columnList = "status, paying_started_at")
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Order extends BaseIdAndTime {
    private static final String ORDER_NUMBER_PREFIX = "ORD-";

    // 결제 대기. PAYING은 결제 결과를 기다리는 중이라 취소·만료할 수 없어 넣지 않는다
    public static final List<OrderStatus> PAYMENT_PENDING_STATUSES = List.of(OrderStatus.CREATED, OrderStatus.PAYMENT_FAILED);
    // 결제가 끝나지 않은 상태. 같은 옵션을 다시 주문하지 못하게 막을 때 쓴다
    public static final List<OrderStatus> PAYMENT_UNFINISHED_STATUSES = List.of(
            OrderStatus.CREATED, OrderStatus.PAYING, OrderStatus.PAYMENT_FAILED);
    // 진행 중인 주문. 회원 탈퇴와 판매자의 진행 중 판매를 확인할 때 쓴다
    public static final List<OrderStatus> ACTIVE_STATUSES = List.of(
            OrderStatus.CREATED, OrderStatus.PAYING, OrderStatus.PAYMENT_FAILED, OrderStatus.PAID, OrderStatus.RETURN_REQUESTED);

    @Column(nullable = false, unique = true, length = 40)
    private String orderNumber;

    @Column(nullable = false)
    private Long buyerId;

    // 키 없이 만든 주문이면 null
    @Column(length = 64)
    private String idempotencyKey;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private OrderStatus status;

    @Embedded
    private OrderAmounts amounts;

    @Column(nullable = false)
    private LocalDateTime expiresAt;

    // 마지막 결제 시도의 키. 늦게 도착한 결과가 이번 시도의 것인지 확인하는 데 쓴다
    @Column(length = 64)
    private String paymentIdempotencyKey;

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

    @Embedded
    private ShippingAddress shippingAddress;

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

    /**
     * 결제 대기 주문을 만든다. 할인과 배송비는 만든 뒤 따로 반영한다.
     *
     * @param idempotencyKey 키 없이 요청했으면 null
     */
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
        order.amounts = OrderAmounts.of(order.items.stream()
                .mapToLong(OrderItem::getLineAmount)
                .sum());

        return order;
    }

    /** 상품 쿠폰 할인을 항목에 붙이고 결제 금액을 다시 계산한다. */
    public void applyProductCouponDiscount(Long orderItemId, long discountAmount) {
        OrderItem item = items.stream()
                .filter(it -> Objects.equals(it.getId(), orderItemId))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("주문에 없는 항목입니다. orderItemId=" + orderItemId));

        item.applyCouponDiscount(discountAmount);
        this.amounts = amounts.withProductDiscount(items.stream().mapToLong(OrderItem::getDiscountAmount).sum());
    }

    public void applyCartCouponDiscount(long cartCouponDiscountAmount) {
        this.amounts = amounts.withCartCouponDiscount(cartCouponDiscountAmount);
    }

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

    /** 상품 쿠폰 할인 후 상품 금액. 장바구니 쿠폰의 최소 주문 금액과 배송비를 정하는 기준이다. */
    public long getProductSubtotal() {
        return amounts.getProductSubtotal();
    }

    /** 배송비를 뺀 결제 금액. 주문을 만들 때 구매자가 본 예상 금액과 비교한다. */
    public long getPayAmountBeforeShipping() {
        return amounts.getPayAmountBeforeShipping();
    }

    public boolean isPaymentPending() {
        return PAYMENT_PENDING_STATUSES.contains(status);
    }

    private void changeStatus(OrderStatus orderStatus, String reason) {
        statusHistories.add(OrderStatusHistory.of(this, this.status, orderStatus, reason));
        this.status = orderStatus;
    }

    private static void validateNoDuplicateOption(List<OrderItemSpec> specs) {
        Set<Long> optionIds = new HashSet<>();

        for (OrderItemSpec spec : specs) {
            if (!optionIds.add(spec.optionId())) {
                throw new DomainException(OrderErrorCode.ORDER_OPTION_DUPLICATED);
            }
        }
    }

    /** 형식: ORD-yyyyMMdd-XXXXXXXX */
    private static String generateOrderNumber(LocalDateTime now) {
        String random = UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
        return ORDER_NUMBER_PREFIX + now.format(DateTimeFormatter.BASIC_ISO_DATE) + "-" + random;
    }

    /** 결제할 수 있는 남은 시간(초). 결제 대기가 아니거나 만료됐으면 0이다. */
    public long remainingPaymentSeconds(LocalDateTime now) {
        if (!isPaymentPending() || !now.isBefore(expiresAt)) {
            return 0;
        }
        return Duration.between(now, expiresAt).getSeconds();
    }

    /** 결제를 시작한다. 멱등키는 시도마다 새로 받는다. */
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

    /** 이 키로 결제 중인지. 맞을 때만 결과를 반영해야 같은 결과가 두 번 반영되지 않는다. */
    public boolean isPayingWith(String paymentIdempotencyKey) {
        return status == OrderStatus.PAYING && Objects.equals(this.paymentIdempotencyKey, paymentIdempotencyKey);
    }

    /** 이 키의 결제가 이미 반영됐는지 */
    public boolean isPaidWith(String paymentIdempotencyKey) {
        return status == OrderStatus.PAID && Objects.equals(this.paymentIdempotencyKey, paymentIdempotencyKey);
    }

    /**
     * 결제 성공을 반영한다.
     * 만료 시각은 확인하지 않는다. 결제 서비스가 이미 만료 전 결제로 판단했기 때문이다.
     */
    public void completePayment(LocalDateTime now) {
        requirePaying();
        this.paidAt = now;
        changeStatus(OrderStatus.PAID, null);
    }

    /** 결제 실패를 반영한다. 만료 전이면 다시 결제할 수 있다. */
    public void failPayment(String reason) {
        requirePaying();
        changeStatus(OrderStatus.PAYMENT_FAILED, reason);
    }

    private void requirePaying() {
        if (status != OrderStatus.PAYING) {
            throw new IllegalStateException("결제 중인 주문만 결제 결과를 반영할 수 있습니다. orderId=" + getId() + ", status=" + status);
        }
    }

    public void cancel(OrderCancelType cancelType, String reason, LocalDateTime now) {
        if (status == OrderStatus.PAYING) {
            throw new DomainException(OrderErrorCode.PAYMENT_IN_PROGRESS);
        }
        if (!isPaymentPending()) {
            throw new DomainException(OrderErrorCode.ORDER_NOT_CANCELABLE);
        }

        this.canceledAt = now;
        this.cancelType = cancelType;
        changeStatus(OrderStatus.CANCELED, reason);
    }

    /** 구매를 확정한다. 배송이 완료된 뒤에만 할 수 있다. */
    public void confirm(ConfirmType confirmType, LocalDateTime now) {
        if (status != OrderStatus.PAID) {
            throw new DomainException(OrderErrorCode.ORDER_NOT_CONFIRMABLE);
        }
        if (deliveredAt == null) {
            throw new DomainException(OrderErrorCode.ORDER_NOT_DELIVERED);
        }

        this.confirmedAt = now;
        this.confirmType = confirmType;
        changeStatus(OrderStatus.CONFIRMED, null);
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

    /** 이미 승인·거절된 주문도 여기서 막힌다. */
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

    /** 배송 완료 후 autoConfirmDays일이 지나 자동으로 확정할 주문인지 */
    public boolean isAutoConfirmable(LocalDateTime now, int autoConfirmDays) {
        return status == OrderStatus.PAID
                && deliveredAt != null
                && !now.isBefore(deliveredAt.plusDays(autoConfirmDays));
    }

    /**
     * 배송 완료 시각을 기록한다. 같은 이벤트가 다시 와도 처음 값을 유지한다.
     * 이미 확정된 주문에도 배송 완료 사실은 남기므로 상태를 확인하지 않는다.
     */
    public void markDelivered(LocalDateTime deliveredAt) {
        if (this.deliveredAt == null) {
            this.deliveredAt = deliveredAt;
        }
    }

    /** 만료 시각과 유예 시간이 모두 지나 취소할 주문인지 */
    public boolean isExpirable(LocalDateTime now, int graceMinutes) {
        return isPaymentPending()
                && !now.isBefore(expiresAt.plusMinutes(graceMinutes));
    }
}
