package com.backend.boundedContext.order.app;

import com.backend.global.exception.DomainException;
import com.backend.global.exception.GlobalErrorCode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * 동시에 처리하는 주문 생성 수를 제한한다 (Bulkhead).
 * 주문 생성은 재고와 쿠폰 잠금을 기다리는 일이 많아, 몰리면 DB 커넥션을 모두 차지해 다른 API까지 멈춘다.
 * 그래서 커넥션을 잡기 전에 기다리게 하고, 오래 걸리면 503으로 돌려보낸다.
 * 서버 한 대 안에서만 세므로 서버가 늘면 전체 허용 수도 그만큼 늘어난다.
 */
@Component
public class OrderCreateGate {

    private final Semaphore permits;
    private final long waitMillis;

    public OrderCreateGate(@Value("${custom.order.createMaxConcurrent:8}") int maxConcurrent,
                           @Value("${custom.order.createWaitMillis:3000}") long waitMillis) {
        this.permits = new Semaphore(maxConcurrent);
        this.waitMillis = waitMillis;
    }

    public <T> T run(Supplier<T> action) {
        boolean acquired;
        try {
            acquired = permits.tryAcquire(waitMillis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DomainException(GlobalErrorCode.SERVICE_BUSY);
        }
        if (!acquired) {
            throw new DomainException(GlobalErrorCode.SERVICE_BUSY);
        }
        try {
            return action.get();
        } finally {
            permits.release();
        }
    }
}
