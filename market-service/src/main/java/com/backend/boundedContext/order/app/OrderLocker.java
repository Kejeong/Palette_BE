package com.backend.boundedContext.order.app;

import com.backend.boundedContext.order.domain.Order;
import com.backend.boundedContext.order.out.OrderRepository;
import com.backend.shared.product.out.ProductApi;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * 재고를 되돌리는 주문 변경(취소, 만료, 반품 승인)의 잠금
 * 항상 상품(읽기) → 주문(쓰기) 순서로 잠근다. 상품 판매 중지·삭제가 상품을 잠근 뒤 주문을 잠그므로 반대로 잡으면 데드락이 난다.
 * 잠금은 커밋까지 유지되므로 호출하는 쪽 트랜잭션 안에서 부른다.
 */
@Component
@RequiredArgsConstructor
public class OrderLocker {

    private final OrderRepository orderRepository;
    private final ProductApi productApi;

    // 없는 주문이면 아무것도 잠그지 않고 empty
    public Optional<Order> lockWithProducts(Long orderId) {
        return lockProductsThenOrder(
                orderRepository.findProductIdsByOrderId(orderId),
                () -> orderRepository.findByIdForUpdate(orderId));
    }

    // 구매자 본인 주문만. 없거나 남의 주문이면 아무것도 잠그지 않고 empty
    public Optional<Order> lockWithProducts(Long orderId, Long buyerId) {
        return lockProductsThenOrder(
                orderRepository.findProductIdsByOrderIdAndBuyerId(orderId, buyerId),
                () -> orderRepository.findByIdAndBuyerIdForUpdate(orderId, buyerId));
    }

    private Optional<Order> lockProductsThenOrder(List<Long> productIds, Supplier<Optional<Order>> lockOrder) {
        if (productIds.isEmpty()) {
            return Optional.empty();
        }
        productApi.lockProductsForOrderChange(productIds);
        return lockOrder.get();
    }
}
