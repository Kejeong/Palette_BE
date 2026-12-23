package com.backend.boundedContext.order.in.dto;

import com.backend.boundedContext.order.domain.Order;
import com.backend.boundedContext.order.domain.OrderItem;
import com.backend.boundedContext.order.domain.OrderReturn;
import com.backend.shared.order.dto.ReturnReasonCode;
import com.backend.shared.order.dto.OrderStatus;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 관리자 반품 목록의 주문 한 건. 배송지·연락처는 넣지 않는다.
 *
 * @param buyerName          구매자 이름. 회원 서비스 조회에 실패했거나 회원이 없으면(탈퇴 등) null
 * @param payAmount          결제 금액(배송비 포함). 실제 환불액은 반품 사유에 따라 이보다 적을 수 있다
 * @param deliveredAt        배송 완료 시각
 * @param returnRejectReason 관리자가 반품을 거절한 사유 (거절되지 않았으면 null)
 */
public record AdminReturnSummaryResponse(
        Long orderId,
        String orderNumber,
        Long buyerId,
        String buyerName,
        OrderStatus status,
        long payAmount,
        long shippingFee,
        LocalDateTime deliveredAt,
        LocalDateTime returnRequestedAt,
        ReturnReasonCode reasonCode,
        String reason,
        LocalDateTime returnedAt,
        LocalDateTime returnRejectedAt,
        String returnRejectReason,
        List<Item> items
) {
    /**
     * @param restoreStock 승인 때 정한 재고 복원 여부 (승인 전이면 null)
     */
    public record Item(
            Long orderItemId,
            Long productId,
            String productName,
            String optionName,
            String sellerName,
            int quantity,
            long lineAmount,
            Boolean restoreStock
    ) {
        static Item from(OrderItem item) {
            return new Item(item.getId(), item.getProductId(), item.getProductName(), item.getOptionName(),
                    item.getSellerName(), item.getQuantity(), item.getLineAmount(), item.getRestoreStock());
        }
    }

    public static AdminReturnSummaryResponse of(Order order, String buyerName) {
        OrderReturn orderReturn = order.getOrderReturn();
        return new AdminReturnSummaryResponse(
                order.getId(),
                order.getOrderNumber(),
                order.getBuyerId(),
                buyerName,
                order.getStatus(),
                order.getPayAmount(),
                order.getShippingFee(),
                order.getDeliveredAt(),
                orderReturn.getRequestedAt(),
                orderReturn.getReasonCode(),
                orderReturn.getReason(),
                orderReturn.getReturnedAt(),
                orderReturn.getRejectedAt(),
                orderReturn.getRejectReason(),
                order.getItems().stream().map(Item::from).toList()
        );
    }
}
