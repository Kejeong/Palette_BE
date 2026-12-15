package com.backend.boundedContext.order.app;

import com.backend.global.exception.DomainException;
import com.backend.global.exception.GlobalErrorCode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * 주문 생성 동시 처리 수 제한 (Bulkhead)
 *
 * <p>주문 생성은 재고·쿠폰 행을 두고 서로 기다리는 일이 많아, 요청이 몰리면 DB 커넥션 풀(10개)이 대기 요청으로 가득 찬다.
 * 동시에 들어갈 수 있는 요청 수에 상한을 두고, 자리가 나기를 잠깐 기다려도 안 나면 503으로 빨리 돌려준다.
 * 줄 서는 곳을 풀 앞(여기)으로 옮겨, 풀이 주문 생성 하나에 다 묶이지 않게 하는 것이 목적이다.
 *
 * <p>트랜잭션(커넥션)을 잡기 전에 거쳐야 하므로 컨트롤러에서 부른다.
 * 이 서버 한 대 안에서만 세는 제한이다(서버가 여러 대면 대수만큼 늘어난다).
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
            acquired = permits.tryAcquire(waitMillis, TimeUnit.MILLISECONDS);  // waitMillis 안에 자리가 안나면 포기
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DomainException(GlobalErrorCode.SERVICE_BUSY);
        }
        if (!acquired) {
            throw new DomainException(GlobalErrorCode.SERVICE_BUSY);
        }
        try {
            return action.get();  // 실제 주문처리
        } finally {
            permits.release();  // 반드시 반납
        }
    }
}
