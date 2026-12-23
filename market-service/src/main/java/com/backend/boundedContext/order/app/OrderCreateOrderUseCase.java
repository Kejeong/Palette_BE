package com.backend.boundedContext.order.app;

import com.backend.boundedContext.order.domain.Cart;
import com.backend.boundedContext.order.domain.CartItem;
import com.backend.boundedContext.order.domain.Order;
import com.backend.boundedContext.order.domain.OrderErrorCode;
import com.backend.boundedContext.order.domain.OrderItem;
import com.backend.boundedContext.order.domain.OrderItemSpec;
import com.backend.boundedContext.order.domain.OrderPolicy;
import com.backend.boundedContext.order.in.dto.OrderCreateResponse;
import com.backend.boundedContext.order.in.dto.PendingOrderConflictResponse;
import com.backend.boundedContext.order.in.dto.PriceChangedResponse;
import com.backend.boundedContext.order.in.dto.ShippingAddressRequest;
import com.backend.boundedContext.order.out.OrderRepository;
import com.backend.global.exception.DomainException;
import com.backend.shared.member.dto.SellerDto;
import com.backend.shared.member.out.MemberApi;
import com.backend.shared.order.dto.OrderStatus;
import com.backend.shared.product.dto.OptionSnapshotDto;
import com.backend.shared.product.out.ProductApi;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * 장바구니에서 고른 항목으로 결제 대기 주문을 만들고 재고를 차감한다.
 *
 * <p>잠금 순서는 장바구니 → 상품(읽기) → 쿠폰 → 재고다. 바꾸면 데드락이 날 수 있다.
 * <ul>
 *     <li>상품 판매 중지는 상품을 잠근 채 주문을 취소하며 쿠폰을 해제한다. 그래서 상품을 쿠폰보다 먼저 잠근다.
 *         읽기 잠금끼리는 막지 않아 같은 상품의 주문은 함께 진행된다.</li>
 *     <li>재고는 여러 주문이 몰리는 곳이라, 잠그는 시간이 가장 짧도록 마지막에 잠근다.</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OrderCreateOrderUseCase {

    private static final int IDEMPOTENCY_KEY_MAX_LENGTH = 64;

    private final OrderSupport orderSupport;
    private final OrderRepository orderRepository;
    private final OrderPolicy orderPolicy;
    private final ProductApi productApi;
    private final MemberApi memberApi;
    private final OrderPricing orderPricing;

    public OrderCreateResponse create(Long buyerId, String idempotencyKey, List<Long> cartItemIds, long expectedTotalPrice,
                                      ShippingAddressRequest shippingAddress) {
        return create(buyerId, idempotencyKey, cartItemIds, expectedTotalPrice, shippingAddress, OrderCouponSelection.NONE);
    }

    public OrderCreateResponse create(Long buyerId, String idempotencyKey, List<Long> cartItemIds, long expectedTotalPrice,
                                      ShippingAddressRequest shippingAddress, OrderCouponSelection coupons) {
        // 탈퇴한 회원도 남은 Access Token으로 요청할 수 있어 먼저 확인한다
        memberApi.checkActiveMember(buyerId);
        validateIdempotencyKey(idempotencyKey);

        // HTTP 조회가 느려도 장바구니를 오래 잠그지 않도록, 잠그기 전에 조회한다
        Optional<Long> mySellerId = memberApi.findSellerByMemberId(buyerId).map(SellerDto::sellerId);

        Cart cart = orderSupport.getCartForUpdate(buyerId);

        // 같은 키의 재요청에는 처음 만든 주문을 그대로 돌려준다. 새로 보낸 배송지는 반영하지 않는다
        // 그 주문이 취소됐으면 키를 다시 쓸 수 없어 409로 알린다
        if (idempotencyKey != null) {
            Optional<Order> existing = orderRepository.findByBuyerIdAndIdempotencyKey(buyerId, idempotencyKey);
            if (existing.isPresent()) {
                if (existing.get().getStatus() == OrderStatus.CANCELED) {
                    throw new DomainException(OrderErrorCode.IDEMPOTENCY_KEY_EXPIRED);
                }
                return OrderCreateResponse.from(existing.get());
            }
        }

        // 재요청을 처리한 뒤에 확인한다. 먼저 확인하면 쿠폰 기능을 끈 뒤 재요청이 409로 막힌다
        orderPricing.validateCouponsAvailable(coupons);

        List<CartItem> cartItems = cartItemIds.stream()
                .distinct()
                .map(cart::getItem)
                .toList();
        cartItems.forEach(item -> validateQuantity(item.getQuantity()));

        List<Long> optionIds = cartItems.stream().map(CartItem::getOptionId).toList();
        Map<Long, OptionSnapshotDto> options = orderSupport.getSaleableOptions(optionIds);

        // 쿠폰보다 먼저 잠근다 (클래스 설명의 잠금 순서)
        productApi.lockProductsForOrderChange(options.values().stream().map(OptionSnapshotDto::productId).distinct().toList());

        validateNotSelfProduct(mySellerId, options.values());
        validateNotInPendingOrder(buyerId, optionIds);

        // 판매자는 장바구니의 옵션을 읽어야 알 수 있어, 장바구니를 잠근 뒤에 조회한다
        Map<Long, String> sellerNames = getSellerNames(options.values());
        List<OrderItemSpec> specs = cartItems.stream()
                .map(item -> toSpec(item, options.get(item.getOptionId()), sellerNames))
                .toList();
        Order order = Order.create(buyerId, idempotencyKey, specs,
                shippingAddress.toShippingAddress(),
                LocalDateTime.now(), orderPolicy.getExpireMinutes());

        // 쿠폰이 없으면 할인도 없으니 저장하기 전에 바로 비교한다
        if (coupons.isEmpty() && order.getTotalPrice() != expectedTotalPrice) {
            throw new DomainException(OrderErrorCode.PRICE_CHANGED, new PriceChangedResponse(order.getTotalPrice()));
        }

        orderRepository.save(order);

        orderPricing.apply(order, coupons, LocalDateTime.now());

        // 쿠폰 할인액은 예약해야 정해지므로 여기서 비교한다. 장바구니처럼 배송비는 빼고 비교한다
        // 금액이 다르면 주문 저장과 쿠폰 예약이 모두 롤백된다
        if (order.getPayAmountBeforeShipping() != expectedTotalPrice) {
            throw new DomainException(OrderErrorCode.PRICE_CHANGED, new PriceChangedResponse(order.getPayAmountBeforeShipping()));
        }

        // 재고는 마지막에 잠근다 (클래스 설명의 잠금 순서)
        productApi.deductStock(order.getItems().stream()
                .map(OrderItem::toStockChangeDto)
                .toList());

        // 개인정보인 배송지와 연락처는 로그에 남기지 않는다
        log.info("주문 생성 orderId={}, totalPrice={}, productDiscountAmount={}, cartCouponDiscountAmount={}, shippingFee={}, payAmount={}",
                order.getId(), order.getTotalPrice(), order.getProductDiscountAmount(), order.getCartCouponDiscountAmount(),
                order.getShippingFee(), order.getPayAmount());

        return OrderCreateResponse.from(order);
    }

    private void validateIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey != null
                && (idempotencyKey.isBlank() || idempotencyKey.length() > IDEMPOTENCY_KEY_MAX_LENGTH)) {
            throw new DomainException(OrderErrorCode.IDEMPOTENCY_KEY_INVALID);
        }
    }

    private void validateQuantity(int quantity) {
        if (quantity > orderPolicy.getCartMaxQuantity()) {
            throw new DomainException(OrderErrorCode.CART_QUANTITY_INVALID);
        }
    }

    private void validateNotSelfProduct(Optional<Long> mySellerId, Collection<OptionSnapshotDto> options) {
        if (mySellerId.isEmpty()) {
            return;
        }

        boolean selfProduct = options.stream()
                .anyMatch(option -> mySellerId.get().equals(option.sellerId()));

        if (selfProduct) {
            throw new DomainException(OrderErrorCode.SELF_PURCHASE_NOT_ALLOWED);
        }
    }

    /**
     * 결제가 끝나지 않은 주문에 든 옵션은 다시 주문할 수 없다.
     * 주문 응답을 받지 못한 구매자도 그 주문서로 돌아갈 수 있도록 주문 ID를 함께 알려 준다.
     */
    private void validateNotInPendingOrder(Long buyerId, List<Long> optionIds) {
        List<Long> pendingOrderIds = orderRepository.findOrderIdsContainingOptions(
                buyerId, optionIds, Order.PAYMENT_UNFINISHED_STATUSES);

        if (!pendingOrderIds.isEmpty()) {
            throw new DomainException(OrderErrorCode.CART_ITEM_IN_PENDING_ORDER,
                    new PendingOrderConflictResponse(pendingOrderIds));
        }
    }

    private Map<Long, String> getSellerNames(Collection<OptionSnapshotDto> options) {
        List<Long> sellerIds = options.stream().map(OptionSnapshotDto::sellerId).distinct().toList();

        Map<Long, String> sellerNames = memberApi.getSellers(sellerIds).stream()
                .collect(Collectors.toMap(SellerDto::sellerId, SellerDto::businessName));

        // 판매 중인 상품인데 판매자가 없으면 데이터 오류다
        if (sellerNames.size() != sellerIds.size()) {
            throw new IllegalStateException("판매자 정보가 없는 상품이 있습니다. sellerIds=" + sellerIds);
        }

        return sellerNames;
    }

    private OrderItemSpec toSpec(CartItem item, OptionSnapshotDto option, Map<Long, String> sellerNames) {
        return new OrderItemSpec(
                item.getId(),
                option.productId(),
                option.optionId(),
                option.sellerId(),
                option.productName(),
                option.optionName(),
                sellerNames.get(option.sellerId()),
                option.price(),
                item.getQuantity(),
                option.listPrice(),
                option.discountRate()
        );
    }
}