package com.backend.boundedContext.order.app;

import com.backend.global.exception.DomainException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OrderCreateGateTest {

    @Test
    @DisplayName("한도(1)가 차 있으면 기다리다 시간이 지나 503-SERVICE_BUSY로 거절하고, 자리가 나면 다시 받는다")
    void rejectsWhenFullAndAcceptsAfterRelease() throws Exception {
        OrderCreateGate gate = new OrderCreateGate(1, 50);
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch leave = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<String> first = pool.submit(() -> gate.run(() -> {
                inside.countDown();
                try {
                    leave.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return "ok";
            }));
            assertThat(inside.await(5, TimeUnit.SECONDS)).isTrue();

            assertThatThrownBy(() -> gate.run(() -> "second"))
                    .isInstanceOf(DomainException.class)
                    .hasFieldOrPropertyWithValue("resultCode", "503-SERVICE_BUSY");

            leave.countDown();
            assertThat(first.get(5, TimeUnit.SECONDS)).isEqualTo("ok");
            assertThat(gate.run(() -> "third")).isEqualTo("third");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("작업이 예외로 끝나도 자리를 돌려준다")
    void releasesPermitOnException() {
        OrderCreateGate gate = new OrderCreateGate(1, 50);

        assertThatThrownBy(() -> gate.run(() -> { throw new IllegalStateException("boom"); }))
                .isInstanceOf(IllegalStateException.class);

        assertThat(gate.run(() -> "again")).isEqualTo("again");
    }
}
