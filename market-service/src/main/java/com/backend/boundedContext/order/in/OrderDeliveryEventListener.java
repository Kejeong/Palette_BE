package com.backend.boundedContext.order.in;

import java.nio.charset.StandardCharsets;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.backend.boundedContext.order.app.OrderFacade;
import com.backend.global.eventConsumer.ProcessedEvents;
import com.backend.global.outbox.EventMessages;
import com.backend.shared.delivery.event.DeliveryCompletedEvent;
import com.backend.shared.event.DomainEvent;
import com.backend.shared.event.EventEnvelope;

import lombok.RequiredArgsConstructor;

/**
 * 배송 완료 이벤트를 받아 주문에 배송 완료 시각을 기록한다.
 * 처리 기록과 주문 변경을 한 트랜잭션에서 저장하므로, 실패하면 둘 다 롤백되고 다시 받을 때 처음부터 처리한다.
 * 계속 실패하면 delivery.events-dlt로 보낸다 (KafkaConsumerConfig).
 */
@Component
@RequiredArgsConstructor
public class OrderDeliveryEventListener {

    // 바꾸면 새 consumer group이 되어 delivery.events를 처음부터 다시 받는다
    static final String GROUP_ID = "market";

    // 처리한 이벤트를 기록할 때 쓰는 이름. 리스너마다 다르게 둔다
    static final String CONSUMER = "market-order-delivery";

    // OutboxKafkaSender가 붙이는 헤더
    private static final String EVENT_TYPE_HEADER = "eventType";

    private static final String HANDLED_EVENT_TYPE = DeliveryCompletedEvent.class.getSimpleName();

    private final OrderFacade orderFacade;
    private final EventMessages eventMessages;
    private final ProcessedEvents processedEvents;

    @KafkaListener(topics = "delivery.events", groupId = GROUP_ID)
    @Transactional
    public void handle(ConsumerRecord<String, String> record) {
        // 이 앱이 모르는 이벤트 타입은 payload를 읽다가 실패하므로, 읽기 전에 헤더로 거른다
        Header eventType = record.headers().lastHeader(EVENT_TYPE_HEADER);
        if (eventType != null && !HANDLED_EVENT_TYPE.equals(new String(eventType.value(), StandardCharsets.UTF_8))) return;

        EventEnvelope<DomainEvent> envelope = eventMessages.read(record.value());
        if (!(envelope.payload() instanceof DeliveryCompletedEvent event)) return;   // 헤더 없이 온 다른 배송 이벤트
        if (!processedEvents.markProcessed(envelope.eventId(), CONSUMER)) return;   // 이미 처리한 이벤트

        orderFacade.markDelivered(event.orderId(), event.deliveredAt());
    }
}
