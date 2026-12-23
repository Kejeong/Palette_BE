package com.backend.boundedContext.order.out;

import com.backend.boundedContext.order.domain.Order;
import com.backend.shared.order.dto.OrderStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface OrderRepository extends JpaRepository<Order, Long>, JpaSpecificationExecutor<Order> {
    @Query("""
            select distinct i.optionId
            from OrderItem i
            where i.order.buyerId = :buyerId
              and i.order.status in :statuses
              and i.optionId in :optionIds
            """)
    List<Long> findOptionIdsInOrders(@Param("buyerId") Long buyerId,
                                     @Param("optionIds") Collection<Long> optionIds,
                                     @Param("statuses") Collection<OrderStatus> statuses);

    @Query("""
            select distinct i.order.id
            from OrderItem i
            where i.order.buyerId = :buyerId
              and i.order.status in :statuses
              and i.optionId in :optionIds
            order by i.order.id
            """)
    List<Long> findOrderIdsContainingOptions(@Param("buyerId") Long buyerId,
                                             @Param("optionIds") Collection<Long> optionIds,
                                             @Param("statuses") Collection<OrderStatus> statuses);

    Optional<Order> findByBuyerIdAndIdempotencyKey(Long buyerId, String idempotencyKey);

    /** 주문 항목까지 한 번에 조회한다. */
    @EntityGraph(attributePaths = "items")
    Optional<Order> findWithItemsByIdAndBuyerId(Long id, Long buyerId);

    /** 결제, 확정, 반품이 겹칠 때 하나씩 처리하도록 주문을 잠근다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from Order o where o.id = :id and o.buyerId = :buyerId")
    Optional<Order> findByIdAndBuyerIdForUpdate(@Param("id") Long id, @Param("buyerId") Long buyerId);

    List<Order> findByBuyerId(Long buyerId, Pageable pageable);

    boolean existsByBuyerIdAndStatusIn(Long buyerId, Collection<OrderStatus> statuses);

    /** 진행 중인 주문이나 환불을 기다리는 반품 주문이 있는지 */
    @Query("""
            select count(o) > 0
            from Order o
            where o.buyerId = :buyerId
              and (o.status in :statuses
                   or (o.status = com.backend.shared.order.dto.OrderStatus.RETURNED and o.orderReturn.refundedAt is null))
            """)
    boolean existsActiveOrRefundPendingByBuyerId(@Param("buyerId") Long buyerId,
                                                 @Param("statuses") Collection<OrderStatus> statuses);

    /** 환불을 확인할 주문. 부분 인덱스 idx_market_order_refund_pending을 쓰므로 조건을 바꿀 때 함께 확인한다. */
    @Query("""
            select o.id
            from Order o
            where o.status = com.backend.shared.order.dto.OrderStatus.RETURNED
              and o.orderReturn.refundedAt is null
              and o.orderReturn.returnedAt <= :returnedBefore
              and o.id > :afterId
            order by o.id
            """)
    List<Long> findRefundCheckTargetIds(@Param("returnedBefore") LocalDateTime returnedBefore,
                                        @Param("afterId") Long afterId,
                                        Pageable pageable);

    @Query("""
            select count(i) > 0
            from OrderItem i
            where i.sellerId = :sellerId
              and i.order.status in :statuses
            """)
    boolean existsSalesBySellerIdAndStatusIn(@Param("sellerId") Long sellerId,
                                             @Param("statuses") Collection<OrderStatus> statuses);

    /** 자동으로 구매 확정할 주문. 배송 완료 전이면 deliveredAt이 null이라 빠진다. */
    @Query("""
            select o.id
            from Order o
            where o.status = :status
              and o.deliveredAt <= :before
              and o.id > :afterId
            order by o.id
            """)
    List<Long> findAutoConfirmTargetIds(@Param("status") OrderStatus status,
                                        @Param("before") LocalDateTime before,
                                        @Param("afterId") Long afterId,
                                        Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from Order o where o.id = :id")
    Optional<Order> findByIdForUpdate(@Param("id") Long id);

    /** 결제 시간이 지난 주문 */
    @Query("""
            select o.id
            from Order o
            where o.status in :statuses
              and o.expiresAt <= :expiredBefore
              and o.id > :afterId
            order by o.id
            """)
    List<Long> findExpireTargetIds(@Param("statuses") Collection<OrderStatus> statuses,
                                   @Param("expiredBefore") LocalDateTime expiredBefore,
                                   @Param("afterId") Long afterId,
                                   Pageable pageable);

    /** 결제 결과를 다시 확인할 주문 */
    @Query("""
            select o.id
            from Order o
            where o.status = com.backend.shared.order.dto.OrderStatus.PAYING
              and o.payingStartedAt <= :startedBefore
              and o.id > :afterId
            order by o.id
            """)
    List<Long> findPayingRecheckTargetIds(@Param("startedBefore") LocalDateTime startedBefore,
                                          @Param("afterId") Long afterId,
                                          Pageable pageable);

    /** 이 상품들이 하나라도 든 주문 */
    @Query("""
            select distinct i.order.id
            from OrderItem i
            where i.productId in :productIds
              and i.order.status in :statuses
            """)
    List<Long> findIdsByProductIdsAndStatusIn(@Param("productIds") Collection<Long> productIds,
                                              @Param("statuses") Collection<OrderStatus> statuses);

    /** 항상 id 순서로 잠가 데드락을 막는다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from Order o where o.id in :ids order by o.id")
    List<Order> findAllByIdInForUpdate(@Param("ids") Collection<Long> ids);

    @Query("""
            select distinct i.productId
            from OrderItem i
            where i.order.id = :orderId
            """)
    List<Long> findProductIdsByOrderId(@Param("orderId") Long orderId);

    /** 구매자 본인의 주문일 때만 상품 ID를 돌려준다. */
    @Query("""
            select distinct i.productId
            from OrderItem i
            where i.order.id = :orderId
              and i.order.buyerId = :buyerId
            """)
    List<Long> findProductIdsByOrderIdAndBuyerId(@Param("orderId") Long orderId, @Param("buyerId") Long buyerId);
}
