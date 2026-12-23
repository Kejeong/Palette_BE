package com.backend.boundedContext.order.app;

import com.backend.boundedContext.order.domain.Cart;
import com.backend.boundedContext.order.domain.CartItem;
import com.backend.boundedContext.order.domain.OrderErrorCode;
import com.backend.global.exception.DomainException;
import com.backend.shared.product.dto.OptionSnapshotDto;
import com.backend.shared.product.out.ProductApi;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 고른 장바구니 항목의 현재 상품 금액 합계. 장바구니 쿠폰의 예상 할인액을 보여 줄 때 쓴다.
 * 판매할 수 없는 항목은 0원으로 본다. 예상 금액이라 재고와 결제 대기 주문은 확인하지 않는다.
 */
@Component
@RequiredArgsConstructor
public class OrderGetCartItemsAmountUseCase {

    private final OrderSupport orderSupport;
    private final ProductApi productApi;

    public long getAmount(Long buyerId, Collection<Long> cartItemIds) {
        if (cartItemIds == null || cartItemIds.isEmpty()) {
            return 0;
        }

        Cart cart = orderSupport.findCart(buyerId)
                .orElseThrow(() -> new DomainException(OrderErrorCode.CART_ITEM_NOT_FOUND));

        List<CartItem> items = cartItemIds.stream()
                .distinct()
                .map(cart::getItem)
                .toList();

        List<Long> optionIds = items.stream().map(CartItem::getOptionId).distinct().toList();
        Map<Long, OptionSnapshotDto> options = productApi.getOptions(optionIds).stream()
                .collect(Collectors.toMap(OptionSnapshotDto::optionId, Function.identity()));

        return items.stream()
                .mapToLong(item -> lineAmount(item, options.get(item.getOptionId())))
                .sum();
    }

    private long lineAmount(CartItem item, OptionSnapshotDto option) {
        if (option == null || !option.saleable()) {
            return 0;
        }
        return Math.multiplyExact(option.price(), item.getQuantity());
    }
}
