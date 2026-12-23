package com.backend.boundedContext.order.domain;

import com.backend.global.exception.DomainException;
import com.backend.global.jpa.entity.BaseIdAndTime;
import com.backend.shared.order.dto.ConfirmedOrderItemDto;
import com.backend.shared.order.dto.PaidOrderItemDto;
import com.backend.shared.product.dto.StockChangeDto;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;


/** 주문 항목. 상품명과 가격은 주문 시점의 값을 저장해 두며, 나중에 상품이 바뀌어도 그대로다. */
@Entity
@Table(name = "market_order_item",
        uniqueConstraints = @UniqueConstraint(name = "uk_market_order_item_option", columnNames = {"order_id", "option_id"}))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class OrderItem extends BaseIdAndTime {

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id")
    private Order order;

    @Column(nullable = false)
    private Long productId;

    @Column(nullable = false)
    private Long optionId;

    @Column(nullable = false)
    private Long sellerId;

    private Long cartItemId;

    @Column(nullable = false, length = 100)
    private String productName;

    @Column(nullable = false, length = 50)
    private String optionName;

    @Column(nullable = false, length = 100)
    private String sellerName;

    @Column(nullable = false)
    private long unitPrice;

    @Column(nullable = false)
    private int quantity;

    @Column(nullable = false)
    private long lineAmount;

    // 주문 시점의 정가. 화면 표시용이고 금액 계산에는 unitPrice만 쓴다
    @Column(nullable = false)
    private long listUnitPrice;

    // 주문 시점의 할인율(%). 화면 표시용이라 저장한 값을 그대로 쓰고 다시 계산하지 않는다. 할인 중이 아니었으면 null
    private Integer discountRate;

    // 상품 쿠폰 할인액. 쿠폰이 붙지 않은 항목은 0
    @Column(nullable = false)
    private long discountAmount;

    private Boolean restoreStock;   // 반품을 승인하기 전이면 null

    static OrderItem create(Order order, OrderItemSpec spec) {
        if (spec.quantity() < 1) {
            throw new DomainException(OrderErrorCode.ORDER_QUANTITY_INVALID);
        }

        OrderItem item = new OrderItem();
        item.order = order;
        item.productId = spec.productId();
        item.optionId = spec.optionId();
        item.sellerId = spec.sellerId();
        item.cartItemId = spec.cartItemId();
        item.productName = spec.productName();
        item.optionName = spec.optionName();
        item.sellerName = spec.sellerName();
        item.unitPrice = spec.unitPrice();
        item.quantity = spec.quantity();
        item.listUnitPrice = spec.listUnitPrice();
        item.discountRate = spec.discountRate();
        item.lineAmount = Math.multiplyExact(spec.unitPrice(), spec.quantity());

        return item;
    }

    void applyCouponDiscount(long discountAmount) {
        // 할인 후 0원이 되는 쿠폰은 정책상 없다. 여기에 걸리면 코드 오류다
        if (discountAmount < 0 || discountAmount >= lineAmount) {
            throw new IllegalArgumentException("상품 쿠폰 할인액이 항목 금액 범위를 벗어났습니다. orderItemId=" + getId()
                    + ", lineAmount=" + lineAmount + ", discountAmount=" + discountAmount);
        }
        this.discountAmount = discountAmount;
    }

    void decideRestoreStock(boolean restore) {
        this.restoreStock = restore;
    }

    public long getDiscountedLineAmount() {
        return lineAmount - discountAmount;
    }

    public StockChangeDto toStockChangeDto() {
        return new StockChangeDto(order.getId(), getId(), optionId, quantity);
    }

    /** 정산에 쓸 구매 확정 이벤트 항목 */
    public ConfirmedOrderItemDto toConfirmedOrderItemDto() {
        return new ConfirmedOrderItemDto(getId(), productId, sellerId, unitPrice, quantity, lineAmount, discountAmount,
                productName, optionName);
    }

    /** 배송 준비에 쓸 결제 완료 이벤트 항목 */
    public PaidOrderItemDto toPaidOrderItemDto() {
        return new PaidOrderItemDto(getId(), productId, optionId, sellerId, sellerName, productName, optionName, quantity);
    }
}
