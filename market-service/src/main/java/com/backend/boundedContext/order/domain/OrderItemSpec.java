package com.backend.boundedContext.order.domain;

/**
 * 주문 항목으로 저장할 주문 시점의 상품 정보
 *
 * @param cartItemId    주문한 장바구니 항목
 * @param unitPrice     주문 단가 (할인 중이면 할인가 + 추가금). 금액 계산에는 이 값만 쓴다
 * @param listUnitPrice 정가 단가 (상품 가격 + 추가금). 화면 표시용이고, 할인이 없으면 unitPrice와 같다
 * @param discountRate  할인율(%). 화면 표시용이고, 할인 중이 아니면 null
 */
public record OrderItemSpec(
        Long cartItemId,
        Long productId,
        Long optionId,
        Long sellerId,
        String productName,
        String optionName,
        String sellerName,
        long unitPrice,
        int quantity,
        long listUnitPrice,
        Integer discountRate
) {
    /** 할인이 없는 항목. 정가와 할인율이 중요하지 않은 테스트에서 쓴다. */
    public OrderItemSpec(Long cartItemId, Long productId, Long optionId, Long sellerId, String productName,
                         String optionName, String sellerName, long unitPrice, int quantity) {
        this(cartItemId, productId, optionId, sellerId, productName, optionName, sellerName, unitPrice, quantity,
                unitPrice, null);
    }
}