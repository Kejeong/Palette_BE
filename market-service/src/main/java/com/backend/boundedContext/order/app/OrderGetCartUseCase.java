package com.backend.boundedContext.order.app;

import com.backend.boundedContext.order.domain.Cart;
import com.backend.boundedContext.order.domain.CartItem;
import com.backend.boundedContext.order.domain.OrderPolicy;
import com.backend.boundedContext.order.domain.UnorderableReason;
import com.backend.boundedContext.order.in.dto.CartItemResponse;
import com.backend.boundedContext.order.in.dto.CartResponse;
import com.backend.shared.member.dto.SellerDto;
import com.backend.shared.member.out.MemberApi;
import com.backend.shared.product.dto.OptionSnapshotDto;
import com.backend.shared.product.out.ProductApi;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 장바구니 조회.
 * 담을 때의 가격과 재고를 보장하지 않고, 조회할 때마다 현재 정보로 다시 계산한다.
 */
@Component
@RequiredArgsConstructor
public class OrderGetCartUseCase {

    private final OrderSupport orderSupport;
    private final ProductApi productApi;
    private final MemberApi memberApi;
    private final OrderPolicy orderPolicy;

    public CartResponse getCart(Long memberId) {
        Optional<Cart> cart = orderSupport.findCart(memberId);

        if (cart.isEmpty() || cart.get().getItems().isEmpty()) {
            return CartResponse.empty();   // 장바구니를 새로 만들지 않는다
        }

        List<CartItem> items = cart.get().getItems();

        List<Long> optionIds = items.stream().map(CartItem::getOptionId).distinct().toList();

        Map<Long, OptionSnapshotDto> options = productApi.getOptions(optionIds).stream()
                .collect(Collectors.toMap(OptionSnapshotDto::optionId, Function.identity()));

        Set<Long> pendingOptionIds = orderSupport.findOptionIdsInPendingOrders(memberId, optionIds);

        Map<Long, String> sellerNames = getSellerNames(options.values());

        List<CartItemResponse> itemResponses = items.stream()
                .map(item -> {
                    OptionSnapshotDto option = options.get(item.getOptionId());
                    String sellerName = option == null ? null : sellerNames.get(option.sellerId());
                    return toResponse(item, option, sellerName, pendingOptionIds.contains(item.getOptionId()));
                })
                .toList();

        return summarize(itemResponses);
    }

    /** 화면 표시용이라 판매자 정보가 없어도 상호명만 비운다. 주문을 만들 때는 오류로 처리한다. */
    private Map<Long, String> getSellerNames(Collection<OptionSnapshotDto> options) {
        List<Long> sellerIds = options.stream().map(OptionSnapshotDto::sellerId).distinct().toList();
        if (sellerIds.isEmpty()) {
            return Map.of();
        }

        return memberApi.getSellers(sellerIds).stream()
                .collect(Collectors.toMap(SellerDto::sellerId, SellerDto::businessName));
    }

    private CartItemResponse toResponse(CartItem item, OptionSnapshotDto option, String sellerName,
                                        boolean inPendingOrder) {
        UnorderableReason reason = UnorderableReason.resolve(option, item.getQuantity(), inPendingOrder);
        long price = option == null ? 0 : option.price();

        return new CartItemResponse(
                item.getId(),
                item.getOptionId(),
                option == null ? null : option.productId(),
                sellerName,
                option == null ? null : option.productName(),
                option == null ? null : option.optionName(),
                option == null ? null : option.thumbnailUrl(),
                price,
                option == null ? 0 : option.listPrice(),
                option == null ? null : option.discountRate(),
                item.getQuantity(),
                price * item.getQuantity(),
                item.isSelected(),
                reason == null,
                reason
        );
    }

    private CartResponse summarize(List<CartItemResponse> items) {
        List<CartItemResponse> selected = items.stream().filter(CartItemResponse::selected).toList();

        long expectedTotalPrice = selected.stream()
                .filter(CartItemResponse::orderable)
                .mapToLong(CartItemResponse::lineAmount)
                .sum();

        boolean orderable = !selected.isEmpty() && selected.stream().allMatch(CartItemResponse::orderable);

        // 주문할 수 있는 항목을 고르지 않았으면 배송비와 남은 금액을 0으로 보여 준다
        boolean hasOrderableSelection = selected.stream().anyMatch(CartItemResponse::orderable);
        long shippingFee = hasOrderableSelection ? orderPolicy.shippingFeeFor(expectedTotalPrice) : 0;
        long remainingForFreeShipping = hasOrderableSelection ? orderPolicy.remainingForFreeShipping(expectedTotalPrice) : 0;

        return new CartResponse(items, selected.size(), expectedTotalPrice, orderable,
                shippingFee, expectedTotalPrice + shippingFee, remainingForFreeShipping);
    }
}
