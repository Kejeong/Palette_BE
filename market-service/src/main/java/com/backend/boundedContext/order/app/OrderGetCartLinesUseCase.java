package com.backend.boundedContext.order.app;

import com.backend.boundedContext.order.domain.Cart;
import com.backend.boundedContext.order.domain.CartItem;
import com.backend.boundedContext.order.domain.OrderErrorCode;
import com.backend.global.exception.DomainException;
import com.backend.shared.order.dto.CartLineDto;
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
 * 고른 장바구니 항목의 현재 가격 정보. 상품 쿠폰 코드를 확인할 때 쓴다.
 * 보낸 순서대로 돌려주고 중복된 ID는 한 번만 담는다. 판매할 수 없는 항목은 단가가 0원이다.
 */
@Component
@RequiredArgsConstructor
public class OrderGetCartLinesUseCase {

    private final OrderSupport orderSupport;
    private final ProductApi productApi;

    public List<CartLineDto> getLines(Long buyerId, Collection<Long> cartItemIds) {
        if (cartItemIds == null || cartItemIds.isEmpty()) {
            return List.of();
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
                .map(item -> toLine(item, options.get(item.getOptionId())))
                .toList();
    }

    private CartLineDto toLine(CartItem item, OptionSnapshotDto option) {
        if (option == null) {
            return new CartLineDto(item.getId(), null, 0, item.getQuantity(), false);
        }
        return new CartLineDto(item.getId(), option.productId(), option.saleable() ? option.price() : 0,
                item.getQuantity(), option.saleable());
    }
}
