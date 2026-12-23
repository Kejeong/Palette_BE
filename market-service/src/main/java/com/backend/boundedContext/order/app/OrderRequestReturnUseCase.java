package com.backend.boundedContext.order.app;

import com.backend.boundedContext.order.domain.Order;
import com.backend.boundedContext.order.domain.OrderErrorCode;
import com.backend.shared.order.dto.ReturnReasonCode;
import com.backend.boundedContext.order.in.dto.ReturnRequestResponse;
import com.backend.boundedContext.order.out.OrderRepository;
import com.backend.global.exception.DomainException;
import com.backend.shared.member.out.MemberApi;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/** 구매자 반품 요청. 재고 복원과 환불은 관리자가 승인할 때 처리한다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class OrderRequestReturnUseCase {

    private final MemberApi memberApi;
    private final OrderRepository orderRepository;

    public ReturnRequestResponse request(Long buyerId, Long orderId, ReturnReasonCode reasonCode, String reason) {
        memberApi.checkActiveMember(buyerId);

        // 구매 확정과 겹칠 수 있어 주문을 잠근다. 먼저 잠근 쪽만 반영된다
        Order order = orderRepository.findByIdAndBuyerIdForUpdate(orderId, buyerId)
                .orElseThrow(() -> new DomainException(OrderErrorCode.ORDER_NOT_FOUND));

        order.requestReturn(reasonCode, reason, LocalDateTime.now());

        // 직접 입력한 상세 사유는 로그에 남기지 않는다
        log.info("반품 요청: orderId={}, reasonCode={}", order.getId(), reasonCode);
        return new ReturnRequestResponse(order.getId(), order.getStatus(), order.getOrderReturn().getRequestedAt());
    }
}
