package com.backend.boundedContext.order.app;

import com.backend.boundedContext.order.domain.Order;
import com.backend.boundedContext.order.domain.OrderErrorCode;
import com.backend.boundedContext.order.domain.OrderItem;
import com.backend.boundedContext.order.domain.ReturnItemDecision;
import com.backend.boundedContext.order.in.dto.ReturnResultResponse;
import com.backend.global.eventPublisher.EventPublisher;
import com.backend.global.exception.DomainException;
import com.backend.shared.order.event.OrderReturnedEvent;
import com.backend.shared.product.dto.StockChangeDto;
import com.backend.shared.product.dto.StockRestoreReason;
import com.backend.shared.product.out.ProductApi;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 관리자 반품 승인.
 * 주문 상태 변경, 재고 복원, 이벤트 발행을 한 트랜잭션에서 처리한다. 환불은 결제 서비스가 이벤트를 받아 처리한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OrderApproveReturnUseCase {

    private final OrderLocker orderLocker;
    private final ProductApi productApi;
    private final EventPublisher eventPublisher;

    public ReturnResultResponse approve(Long orderId, List<ReturnItemDecision> decisions) {
        // 다른 관리자의 승인·거절과 겹칠 수 있다. 주문을 잠그므로 먼저 온 요청만 처리된다
        Order order = orderLocker.lockWithProducts(orderId)
                .orElseThrow(() -> new DomainException(OrderErrorCode.ORDER_NOT_FOUND));

        LocalDateTime now = LocalDateTime.now();
        order.approveReturn(decisions, now);

        List<StockChangeDto> restoreItems = order.getItems().stream()
                .filter(item -> Boolean.TRUE.equals(item.getRestoreStock()))
                .map(OrderItem::toStockChangeDto)
                .toList();
        // 삭제된 상품이나 옵션이면 예외가 나고 반품 승인까지 모두 롤백된다
        if (!restoreItems.isEmpty()) {
            productApi.restoreStock(restoreItems, StockRestoreReason.RETURN_RESTORE);
        }

        // 결제 금액 전액을 보내지만 결제 서비스는 대조용으로만 쓴다. 실제 환불액은 반품 사유에 따라 달라진다
        eventPublisher.publish(new OrderReturnedEvent(order.getId(), order.getBuyerId(), order.getPayAmount(),
                order.getOrderReturn().getReturnedAt(), order.getOrderReturn().getReasonCode()));

        log.info("반품 승인: orderId={}, itemCount={}, restoreItemCount={}, refundAmount={}",
                order.getId(), order.getItems().size(), restoreItems.size(), order.getPayAmount());
        return new ReturnResultResponse(order.getId(), order.getStatus(), null);
    }
}
