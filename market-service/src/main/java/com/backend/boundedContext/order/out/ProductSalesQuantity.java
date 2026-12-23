package com.backend.boundedContext.order.out;

/** 상품 하나의 결제 수량 합 */
public record ProductSalesQuantity(Long productId, long quantity) {
}
