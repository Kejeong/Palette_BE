package com.backend.boundedContext.order.app;

import com.backend.boundedContext.order.domain.Order;
import com.backend.boundedContext.order.out.OrderRepository;
import com.backend.shared.product.out.ProductApi;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class OrderLockerTest {

    private static final Long ORDER_ID = 500L;
    private static final Long BUYER_ID = 3L;
    private static final List<Long> PRODUCT_IDS = List.of(10L, 11L);

    @Mock OrderRepository orderRepository;
    @Mock ProductApi productApi;
    @InjectMocks OrderLocker orderLocker;

    @Test
    @DisplayName("상품을 먼저 잠그고 주문을 잠근다")
    void lockWithProducts() {
        Order order = mock(Order.class);
        given(orderRepository.findProductIdsByOrderId(ORDER_ID)).willReturn(PRODUCT_IDS);
        given(orderRepository.findByIdForUpdate(ORDER_ID)).willReturn(Optional.of(order));

        assertThat(orderLocker.lockWithProducts(ORDER_ID)).containsSame(order);

        InOrder inOrder = inOrder(orderRepository, productApi);
        inOrder.verify(productApi).lockProductsForOrderChange(PRODUCT_IDS);
        inOrder.verify(orderRepository).findByIdForUpdate(ORDER_ID);
    }

    @Test
    @DisplayName("구매자 주문: 구매자까지 확인하는 조회로 상품을 먼저 잠그고 주문을 잠근다")
    void lockWithProducts_buyer() {
        Order order = mock(Order.class);
        given(orderRepository.findProductIdsByOrderIdAndBuyerId(ORDER_ID, BUYER_ID)).willReturn(PRODUCT_IDS);
        given(orderRepository.findByIdAndBuyerIdForUpdate(ORDER_ID, BUYER_ID)).willReturn(Optional.of(order));

        assertThat(orderLocker.lockWithProducts(ORDER_ID, BUYER_ID)).containsSame(order);

        InOrder inOrder = inOrder(orderRepository, productApi);
        inOrder.verify(productApi).lockProductsForOrderChange(PRODUCT_IDS);
        inOrder.verify(orderRepository).findByIdAndBuyerIdForUpdate(ORDER_ID, BUYER_ID);
        verify(orderRepository, never()).findByIdForUpdate(any());
    }

    @Test
    @DisplayName("없는 주문이면 상품도 주문도 잠그지 않고 empty")
    void lockWithProducts_notFound() {
        given(orderRepository.findProductIdsByOrderId(ORDER_ID)).willReturn(List.of());

        assertThat(orderLocker.lockWithProducts(ORDER_ID)).isEmpty();
        verifyNoInteractions(productApi);
        verify(orderRepository, never()).findByIdForUpdate(any());
    }

    @Test
    @DisplayName("없거나 남의 주문이면 상품도 주문도 잠그지 않고 empty")
    void lockWithProducts_buyer_notFound() {
        given(orderRepository.findProductIdsByOrderIdAndBuyerId(ORDER_ID, BUYER_ID)).willReturn(List.of());

        assertThat(orderLocker.lockWithProducts(ORDER_ID, BUYER_ID)).isEmpty();
        verifyNoInteractions(productApi);
        verify(orderRepository, never()).findByIdAndBuyerIdForUpdate(any(), any());
    }
}
