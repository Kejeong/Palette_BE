package com.backend.boundedContext.order.app;

import com.backend.shared.order.dto.CartOptionDto;
import com.backend.shared.order.dto.PurchasedProductDto;
import com.backend.shared.order.dto.CartLineDto;
import com.backend.boundedContext.order.domain.ReturnFilter;
import com.backend.boundedContext.order.domain.ReturnItemDecision;
import com.backend.shared.order.dto.ReturnReasonCode;
import com.backend.boundedContext.order.in.dto.*;
import com.backend.global.page.PageResponse;
import com.backend.shared.order.dto.OrderCancelType;
import com.backend.shared.order.dto.OrderSummaryDto;
import com.backend.shared.order.dto.OrderStatus;
import com.backend.shared.order.dto.ReviewableOrderItemDto;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** 주문 컨텍스트의 진입점. 트랜잭션은 여기서 연다. 결제·배송 서비스를 HTTP로 부르는 작업만 UseCase가 필요한 만큼 직접 연다. */
@Service
@RequiredArgsConstructor
public class OrderFacade {

    private final OrderGetCartUseCase orderGetCartUseCase;
    private final OrderSalesStatsUseCase orderSalesStatsUseCase;
    private final OrderGetBuyerProductsUseCase orderGetBuyerProductsUseCase;
    private final OrderAddCartItemUseCase orderAddCartItemUseCase;
    private final OrderUpdateCartItemUseCase orderUpdateCartItemUseCase;
    private final OrderSelectAllCartItemsUseCase orderSelectAllCartItemsUseCase;
    private final OrderDeleteCartItemsUseCase orderDeleteCartItemsUseCase;
    private final OrderCreateOrderUseCase orderCreateOrderUseCase;
    private final OrderGetOrdersUseCase orderGetOrdersUseCase;
    private final OrderGetOrderDetailUseCase orderGetOrderDetailUseCase;
    private final OrderPayOrderUseCase orderPayOrderUseCase;
    private final OrderRecheckPayingOrdersUseCase orderRecheckPayingOrdersUseCase;
    private final OrderCheckRefundsUseCase orderCheckRefundsUseCase;
    private final OrderCancelOrderUseCase orderCancelOrderUseCase;
    private final OrderConfirmOrderUseCase orderConfirmOrderUseCase;
    private final OrderRequestReturnUseCase orderRequestReturnUseCase;
    private final OrderGetAdminReturnsUseCase orderGetAdminReturnsUseCase;
    private final OrderApproveReturnUseCase orderApproveReturnUseCase;
    private final OrderRejectReturnUseCase orderRejectReturnUseCase;
    private final OrderAutoConfirmOrdersUseCase orderAutoConfirmOrdersUseCase;
    private final OrderExpireOrdersUseCase orderExpireOrdersUseCase;
    private final OrderGetRecentOrdersUseCase orderGetRecentOrdersUseCase;
    private final OrderCheckActiveOrdersUseCase orderCheckActiveOrdersUseCase;
    private final OrderGetSellerOrderItemsUseCase orderGetSellerOrderItemsUseCase;
    private final OrderCancelPendingOrdersUseCase orderCancelPendingOrdersUseCase;
    private final OrderMarkDeliveredUseCase orderMarkDeliveredUseCase;
    private final OrderFindConfirmedOrderItemUseCase orderFindConfirmedOrderItemUseCase;
    private final OrderGetCartItemsAmountUseCase orderGetCartItemsAmountUseCase;
    private final OrderGetCartLinesUseCase orderGetCartLinesUseCase;

    // ---------- 장바구니 ----------
    @Transactional(readOnly = true)
    public CartResponse getCart(Long memberId) {
        return orderGetCartUseCase.getCart(memberId);
    }

    @Transactional
    public CartItemAddResponse addCartItem(Long memberId, Long optionId, int quantity) {
        return orderAddCartItemUseCase.add(memberId, optionId, quantity);
    }

    @Transactional
    public void updateCartItem(Long memberId, Long itemId, Integer quantity, Boolean selected) {
        orderUpdateCartItemUseCase.update(memberId, itemId, quantity, selected);
    }

    @Transactional
    public void selectAllCartItems(Long memberId, boolean selected) {
        orderSelectAllCartItemsUseCase.selectAll(memberId, selected);
    }

    @Transactional
    public void deleteCartItems(Long memberId, List<Long> itemIds) {
        orderDeleteCartItemsUseCase.delete(memberId, itemIds);
    }

    // ---------- 주문 ----------
    @Transactional
    public OrderCreateResponse createOrder(Long buyerId, String idempotencyKey, List<Long> cartItemIds, long expectedTotalPrice,
                                           ShippingAddressRequest shippingAddress, OrderCouponSelection coupons) {
        return orderCreateOrderUseCase.create(buyerId, idempotencyKey, cartItemIds, expectedTotalPrice, shippingAddress, coupons);
    }

    @Transactional(readOnly = true)
    public PageResponse<OrderSummaryResponse> getOrders(Long buyerId, List<OrderStatus> statuses, LocalDate from, LocalDate to, Pageable pageable) {
        return orderGetOrdersUseCase.getOrders(buyerId, statuses, from, to, pageable);
    }

    /** 결제·배송 정보를 HTTP로 조회하므로 트랜잭션을 여기서 열지 않는다. */
    public OrderDetailResponse getOrderDetail(Long buyerId, Long orderId) {
        return orderGetOrderDetailUseCase.getOrderDetail(buyerId, orderId);
    }

    /** 결제를 HTTP로 요청하므로 트랜잭션을 여기서 열지 않는다. */
    public OrderPayResponse payOrder(Long buyerId, Long orderId) {
        return orderPayOrderUseCase.pay(buyerId, orderId);
    }

    @Transactional
    public OrderCancelResponse cancelOrder(Long buyerId, Long orderId) {
        return orderCancelOrderUseCase.cancel(buyerId, orderId);
    }

    @Transactional
    public OrderConfirmResponse confirmOrder(Long buyerId, Long orderId) {
        return orderConfirmOrderUseCase.confirm(buyerId, orderId);
    }

    // ---------- 반품 ----------
    @Transactional
    public ReturnRequestResponse requestReturn(Long buyerId, Long orderId, ReturnReasonCode reasonCode, String reason) {
        return orderRequestReturnUseCase.request(buyerId, orderId, reasonCode, reason);
    }

    @Transactional(readOnly = true)
    public PageResponse<AdminReturnSummaryResponse> getAdminReturns(ReturnFilter filter, Pageable pageable) {
        return orderGetAdminReturnsUseCase.getReturns(filter, pageable);
    }

    @Transactional
    public ReturnResultResponse approveReturn(Long orderId, List<ReturnItemDecision> decisions) {
        return orderApproveReturnUseCase.approve(orderId, decisions);
    }

    @Transactional
    public ReturnResultResponse rejectReturn(Long orderId, String reason) {
        return orderRejectReturnUseCase.reject(orderId, reason);
    }

    // ---------- 스케줄러와 이벤트 ----------
    @Transactional(readOnly = true)
    public List<Long> findAutoConfirmTargetIds(LocalDateTime now, Long afterId, int limit) {
        return orderAutoConfirmOrdersUseCase.findTargetIds(now, afterId, limit);
    }

    @Transactional
    public boolean autoConfirmOrder(Long orderId, LocalDateTime now) {
        return orderAutoConfirmOrdersUseCase.autoConfirm(orderId, now);
    }

    @Transactional
    public void markDelivered(Long orderId, LocalDateTime deliveredAt) {
        orderMarkDeliveredUseCase.markDelivered(orderId, deliveredAt);
    }

    @Transactional(readOnly = true)
    public List<Long> findExpireTargetIds(LocalDateTime now, Long afterId, int limit) {
        return orderExpireOrdersUseCase.findTargetIds(now, afterId, limit);
    }

    @Transactional
    public boolean expireOrder(Long orderId, LocalDateTime now) {
        return orderExpireOrdersUseCase.expire(orderId, now);
    }

    @Transactional(readOnly = true)
    public List<Long> findPayingRecheckTargetIds(LocalDateTime now, Long afterId, int limit) {
        return orderRecheckPayingOrdersUseCase.findTargetIds(now, afterId, limit);
    }

    /** 결제를 HTTP로 다시 요청하므로 트랜잭션을 여기서 열지 않는다. */
    public boolean recheckPayingOrder(Long orderId, LocalDateTime now) {
        return orderRecheckPayingOrdersUseCase.recheck(orderId, now);
    }

    @Transactional(readOnly = true)
    public List<Long> findRefundCheckTargetIds(LocalDateTime now, Long afterId, int limit) {
        return orderCheckRefundsUseCase.findTargetIds(now, afterId, limit);
    }

    /** 결제 내역을 HTTP로 조회하므로 트랜잭션을 여기서 열지 않는다. */
    public boolean checkRefund(Long orderId, LocalDateTime now) {
        return orderCheckRefundsUseCase.check(orderId, now);
    }

    // ---------- 다른 컨텍스트에 제공 (OrderApi) ----------
    @Transactional(readOnly = true)
    public List<OrderSummaryDto> getRecentOrders(Long buyerId, int limit) {
        return orderGetRecentOrdersUseCase.getRecentOrders(buyerId, limit);
    }

    @Transactional(readOnly = true)
    public boolean hasActiveOrders(Long buyerId) {
        return orderCheckActiveOrdersUseCase.hasActiveOrders(buyerId);
    }

    @Transactional(readOnly = true)
    public boolean hasActiveSales(Long sellerId) {
        return orderCheckActiveOrdersUseCase.hasActiveSales(sellerId);
    }

    @Transactional(readOnly = true)
    public Map<Long, Long> getSalesQuantities(Collection<Long> productIds, LocalDateTime paidSince) {
        return orderSalesStatsUseCase.getSalesQuantities(productIds, paidSince);
    }

    @Transactional(readOnly = true)
    public List<Long> findProductIdsWithSalesChanged(LocalDateTime from, LocalDateTime to) {
        return orderSalesStatsUseCase.findProductIdsWithSalesChanged(from, to);
    }

    @Transactional(readOnly = true)
    public List<Long> findProductIdsPaidBetween(LocalDateTime from, LocalDateTime to) {
        return orderSalesStatsUseCase.findProductIdsPaidBetween(from, to);
    }

    @Transactional(readOnly = true)
    public List<PurchasedProductDto> getRecentPurchases(Long buyerId, LocalDateTime paidSince, int limit) {
        return orderGetBuyerProductsUseCase.getRecentPurchases(buyerId, paidSince, limit);
    }

    @Transactional(readOnly = true)
    public List<CartOptionDto> getCartOptions(Long buyerId) {
        return orderGetBuyerProductsUseCase.getCartOptions(buyerId);
    }

    @Transactional(readOnly = true)
    public Optional<ReviewableOrderItemDto> findConfirmedOrderItem(Long buyerId, Long orderItemId) {
        return orderFindConfirmedOrderItemUseCase.find(buyerId, orderItemId);
    }

    /** 판매자 화면용 조회. OrderApi가 아니라 컨트롤러가 부른다. */
    @Transactional(readOnly = true)
    public PageResponse<SellerOrderItemResponse> getSellerOrderItems(Long memberId, OrderStatus status,
                                                                     LocalDate from, LocalDate to,
                                                                     String keyword, Pageable pageable) {
        return orderGetSellerOrderItemsUseCase.getSellerOrderItems(memberId, status, from, to, keyword, pageable);
    }

    /** 상품이 판매 중지되거나 삭제되면 부른다. 결제 중인 주문은 판매 중일 때 결제를 시작했으므로 취소하지 않는다. */
    @Transactional
    public int cancelPendingOrders(Collection<Long> productIds, OrderCancelType cancelType) {
        return orderCancelPendingOrdersUseCase.cancel(productIds, cancelType, LocalDateTime.now());
    }

    @Transactional(readOnly = true)
    public long getCartItemsAmount(Long buyerId, Collection<Long> cartItemIds) {
        return orderGetCartItemsAmountUseCase.getAmount(buyerId, cartItemIds);
    }

    @Transactional(readOnly = true)
    public List<CartLineDto> getCartLines(Long buyerId, Collection<Long> cartItemIds) {
        return orderGetCartLinesUseCase.getLines(buyerId, cartItemIds);
    }
}
