package com.backend.boundedContext.product.app;

import com.backend.boundedContext.product.domain.OptionStock;
import com.backend.boundedContext.product.domain.StockChangeType;
import com.backend.boundedContext.product.domain.StockHistory;
import com.backend.boundedContext.product.domain.ProductErrorCode;
import com.backend.boundedContext.product.out.OptionStockRepository;
import com.backend.boundedContext.product.out.StockHistoryRepository;
import com.backend.global.exception.DomainException;
import jakarta.persistence.EntityManager;
import com.backend.shared.product.dto.StockChangeDto;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class ProductDeductStockUseCase {
    private final ProductSupport productSupport;
    private final StockHistoryRepository stockHistoryRepository;
    private final OptionStockRepository optionStockRepository;
    private final EntityManager entityManager;

    /** 재고 행 락을 기다리는 최대 시간(ms). 넘으면 PessimisticLockingFailureException → 409 LOCK_CONFLICT. 기다리며 DB 커넥션을 쥐는 시간을 막는다 */
    @Value("${palette.stock.lock-timeout-ms:3000}")
    private long lockTimeoutMs;

    /**
     * 주문 생성 시 재고를 차감한다. 하나라도 실패하면 예외가 나서 호출한 쪽 트랜잭션 전체가 롤백된다.
     * 이미 차감한 주문 항목은 건너뛴다. 같은 요청이 동시에 와도 이력의 유니크 키(주문 항목·사유)가 한 번만 처리되게 막는다.
     * 옵션이 품절로 바뀐 상품 ID를 돌려준다 (검색 색인의 품절 여부를 다시 맞출 상품).
     *
     * <p>재고 행을 먼저 잠가 읽지 않고, 읽기 작업(상품 읽기 잠금, 판매 가능 여부)을 모두 끝낸 뒤 조건부 UPDATE로 뺀다.
     * 재고 행 잠금은 UPDATE부터 커밋까지만 걸린다. 여러 옵션은 옵션 ID 순으로 빼서 서로 엇갈려 기다리지 않는다.
     */
    public Set<Long> deductStock(List<StockChangeDto> items) {
        if (items.isEmpty()) return Set.of();

        Map<Long, OptionStock> stocks = productSupport.readStocksForDeduct(
                items.stream().map(StockChangeDto::optionId).toList());
        Set<Long> deducted = productSupport.findProcessedOrderItemIds(
                items.stream().map(StockChangeDto::orderItemId).toList(), StockChangeType.ORDER_DEDUCT);

        List<StockChangeDto> targets = items.stream()
                .filter(item -> !deducted.contains(item.orderItemId()))
                .sorted(Comparator.comparing(StockChangeDto::optionId))
                .toList();
        // 판매 가능 여부와 수량을 먼저 모두 확인해서, 재고 행 잠금 구간에는 UPDATE와 이력 저장만 남긴다
        targets.forEach(item -> stocks.get(item.optionId()).checkDeductable(item.quantity()));

        if (!targets.isEmpty()) {
            setLockTimeout();
        }

        Set<Long> soldOutChanged = new HashSet<>();
        for (StockChangeDto item : targets) {
            OptionStock stock = stocks.get(item.optionId());
            Integer stockAfter = optionStockRepository.deductIfEnough(item.optionId(), item.quantity(), LocalDateTime.now());
            if (stockAfter == null) {
                throw new DomainException(ProductErrorCode.OUT_OF_STOCK);
            }
            entityManager.detach(stock);   // 메모리의 재고는 옛 값이라 버린다. 다음에 읽으면 DB 값으로 읽힌다
            stockHistoryRepository.save(StockHistory.ofOrder(
                    stock.getOption(), stockAfter, StockChangeType.ORDER_DEDUCT, -item.quantity(), item.orderId(), item.orderItemId()));
            if (stockAfter == 0) {   // 차감 전에는 quantity(1 이상) 이상이었으므로 0이 되면 품절로 바뀐 것
                soldOutChanged.add(stock.getOption().getProduct().getId());
            }
        }
        return soldOutChanged;
    }

    /**
     * 이 트랜잭션 안에서만 락 대기 시간을 제한한다 (SET LOCAL과 같다. 커밋·롤백 때 원래대로 돌아간다).
     * 재고 행 락은 다른 주문이 끝나야 풀리므로, 몰릴 때 오래 기다리며 커넥션을 붙잡는 대신 빨리 실패시킨다.
     */
    private void setLockTimeout() {
        entityManager.createNativeQuery("select set_config('lock_timeout', :timeout, true)")
                .setParameter("timeout", lockTimeoutMs + "ms")
                .getSingleResult();
    }
}
