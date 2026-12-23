package com.backend.boundedContext.order.app;

import com.backend.boundedContext.order.out.CartRepository;
import com.backend.boundedContext.order.out.OrderItemRepository;
import com.backend.shared.order.dto.CartOptionDto;
import com.backend.shared.order.dto.PurchasedProductDto;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/** 구매자가 산 상품과 장바구니에 담은 옵션. 상품 추천의 기준으로 쓴다. */
@Service
@RequiredArgsConstructor
public class OrderGetBuyerProductsUseCase {
    private final OrderItemRepository orderItemRepository;
    private final CartRepository cartRepository;

    /** 결제한 뒤 취소하거나 반품한 주문은 뺀다. */
    public List<PurchasedProductDto> getRecentPurchases(Long buyerId, LocalDateTime paidSince, int limit) {
        return orderItemRepository.findRecentPurchases(buyerId, paidSince, OrderSalesStatsUseCase.COUNTED, Limit.of(limit));
    }

    public List<CartOptionDto> getCartOptions(Long buyerId) {
        return cartRepository.findOptionsByMemberId(buyerId);
    }
}
