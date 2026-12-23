package com.backend.boundedContext.order.app;

import com.backend.boundedContext.order.domain.Order;
import com.backend.boundedContext.order.domain.OrderErrorCode;
import com.backend.boundedContext.order.domain.OrderPolicy;
import com.backend.boundedContext.order.in.dto.ReturnResultResponse;
import com.backend.boundedContext.order.out.OrderRepository;
import com.backend.global.exception.DomainException;
import com.backend.shared.order.dto.ConfirmType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * 관리자 반품 거절.
 * 자동 확정일이 이미 지났으면 바로 구매 확정하고, 아니면 자동 확정을 기다린다. 거절해도 기간은 늘어나지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OrderRejectReturnUseCase {

    private final OrderRepository orderRepository;
    private final OrderPolicy orderPolicy;
    private final OrderConfirmSupport orderConfirmSupport;

    public ReturnResultResponse reject(Long orderId, String reason) {
        // 다른 관리자의 승인·거절과 겹칠 수 있다. 주문을 잠그므로 먼저 온 요청만 처리된다
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new DomainException(OrderErrorCode.ORDER_NOT_FOUND));

        LocalDateTime now = LocalDateTime.now();
        order.rejectReturn(reason, now);

        boolean immediateConfirm = order.isAutoConfirmable(now, orderPolicy.getAutoConfirmDays());
        if (immediateConfirm) {
            orderConfirmSupport.confirm(order, ConfirmType.RETURN_REJECTED, now);
        }

        // 직접 입력한 거절 사유는 로그에 남기지 않는다
        log.info("반품 거절: orderId={}, immediateConfirm={}", order.getId(), immediateConfirm);
        return new ReturnResultResponse(order.getId(), order.getStatus(), order.getConfirmType());
    }
}
