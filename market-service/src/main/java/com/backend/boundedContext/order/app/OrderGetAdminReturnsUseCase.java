package com.backend.boundedContext.order.app;

import com.backend.boundedContext.order.domain.Order;
import com.backend.boundedContext.order.domain.ReturnFilter;
import com.backend.boundedContext.order.in.dto.AdminReturnSummaryResponse;
import com.backend.boundedContext.order.out.OrderRepository;
import com.backend.global.page.PageResponse;
import com.backend.shared.member.out.MemberApi;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.backend.boundedContext.order.out.OrderSpecifications.returnFilter;

/**
 * 관리자 반품 목록.
 * 처리를 기다리는 반품은 먼저 요청한 순서로, 나머지는 최근에 요청한 순서로 보여 준다. 요청의 sort 값은 쓰지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OrderGetAdminReturnsUseCase {

    private static final Sort OLDEST_REQUEST_FIRST = Sort.by(Sort.Order.asc("orderReturn.requestedAt"), Sort.Order.asc("id"));
    private static final Sort LATEST_REQUEST_FIRST = Sort.by(Sort.Order.desc("orderReturn.requestedAt"), Sort.Order.desc("id"));

    private final OrderRepository orderRepository;
    private final MemberApi memberApi;

    public PageResponse<AdminReturnSummaryResponse> getReturns(ReturnFilter filter, Pageable pageable) {
        Sort sort = filter == ReturnFilter.REQUESTED ? OLDEST_REQUEST_FIRST : LATEST_REQUEST_FIRST;
        Pageable sorted = PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), sort);

        Page<Order> orders = orderRepository.findAll(returnFilter(filter), sorted);
        Map<Long, String> buyerNames = getBuyerNames(orders.getContent());
        return PageResponse.from(orders, order -> AdminReturnSummaryResponse.of(order, buyerNames.get(order.getBuyerId())));
    }

    /** 구매자 이름은 화면 표시용이라, 조회에 실패해도 이름 없이 목록을 보여 준다. */
    private Map<Long, String> getBuyerNames(List<Order> orders) {
        List<Long> buyerIds = orders.stream().map(Order::getBuyerId).distinct().toList();
        if (buyerIds.isEmpty()) {
            return Map.of();
        }

        try {
            // toMap은 값이 null이면 예외가 나므로 HashMap에 직접 담는다
            Map<Long, String> names = new HashMap<>();
            memberApi.getMembers(buyerIds).forEach(member -> names.put(member.id(), member.name()));
            return names;
        } catch (RuntimeException e) {
            log.warn("회원 조회에 실패해 관리자 반품 목록을 구매자 이름 없이 응답합니다: buyerIds={}, reason={}", buyerIds, e.getMessage());
            return Map.of();
        }
    }
}
