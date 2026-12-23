package com.backend.boundedContext.order.domain;

import com.backend.shared.product.dto.OptionSnapshotDto;
import com.backend.shared.product.dto.ProductUnsaleableReason;

/** 장바구니 항목을 주문할 수 없는 사유 */
public enum UnorderableReason {
    PRODUCT_DELETED,     // 상품이 삭제됐거나 존재하지 않음
    OPTION_DELETED,      // 옵션이 삭제됨
    PRODUCT_STOPPED,     // 판매중지
    CATEGORY_INACTIVE,   // 카테고리 비활성
    SOLD_OUT,            // 품절 (옵션 재고 0)
    STOCK_INSUFFICIENT,  // 재고가 담은 수량보다 적음
    IN_PENDING_ORDER;    // 결제 대기 중인 주문에 포함

    /**
     * 주문할 수 없는 사유를 찾는다. 주문할 수 있으면 null이다.
     *
     * @param option 옵션의 현재 정보. 옵션이 없으면 null
     */
    public static UnorderableReason resolve(OptionSnapshotDto option, int quantity, boolean inPendingOrder) {
        if (option == null) return PRODUCT_DELETED;
        if (!option.saleable()) return fromUnsaleable(option.unsaleableReason());
        if (option.stock() == 0) return SOLD_OUT;
        if (option.stock() < quantity) return STOCK_INSUFFICIENT;
        if (inPendingOrder) return IN_PENDING_ORDER;

        return null;
    }

    private static UnorderableReason fromUnsaleable(ProductUnsaleableReason reason) {
        if (reason == null) {
            throw new IllegalStateException("판매 불가 옵션에 사유가 없습니다.");
        }

        return switch (reason) {
            case PRODUCT_DELETED -> PRODUCT_DELETED;
            case OPTION_DELETED -> OPTION_DELETED;
            case PRODUCT_STOPPED -> PRODUCT_STOPPED;
            case CATEGORY_INACTIVE -> CATEGORY_INACTIVE;
        };
    }
}
