package com.backend.boundedContext.order.in;

import com.backend.boundedContext.order.app.OrderCreateGate;
import com.backend.boundedContext.order.app.OrderFacade;
import com.backend.boundedContext.order.in.dto.*;
import com.backend.global.page.PageResponse;
import com.backend.global.rsData.RsData;
import com.backend.global.security.AuthMember;
import com.backend.shared.order.dto.OrderStatus;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.data.domain.Pageable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

/**
 * 주문 API
 */
@Tag(name = "주문", description = "주문 생성·조회·취소·구매확정·반품 요청")
@RestController
@RequestMapping("/api/v1/orders")
@RequiredArgsConstructor
public class ApiV1OrderController {

    private final OrderFacade orderFacade;
    private final OrderCreateGate orderCreateGate;

    @Operation(summary = "주문 생성", description = "주문을 생성하고 재고를 차감한다. 쿠폰은 상품·장바구니 각 1개까지 예약한다(설정이 꺼져 있으면 409-ORDER_COUPON_NOT_AVAILABLE). "
            + "결제 금액 = 상품 금액 합계 - 쿠폰 할인 + 배송비(상품 쿠폰 할인 후 30,000원 이상 0원, 미만 2,500원). "
            + "expectedTotalPrice(배송비 제외 금액)가 다르면 409-PRICE_CHANGED(data.currentAmount). "
            + "status: 새 주문은 CREATED, 같은 Idempotency-Key 재요청은 그 주문의 지금 상태.")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public RsData<OrderCreateResponse> createOrder(
            @AuthenticationPrincipal AuthMember authMember,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody OrderCreateRequest request
    ) {
        // 동시에 처리할 주문 생성 수를 제한한다(커넥션을 잡기 전에 거쳐야 해서 트랜잭션 밖인 여기서 건다)
        OrderCreateResponse response = orderCreateGate.run(() -> orderFacade.createOrder(
                authMember.memberId(), idempotencyKey, request.cartItemIds(), request.expectedTotalPrice(),
                request.shippingAddress(), request.toCouponSelection()));
        return RsData.of("201-1", "주문을 생성했습니다.", response);
    }

    @Operation(summary = "내 주문 목록", description = "최신주문일을 기준으로 내 주문 목록을 조회한다.")
    @GetMapping
    public RsData<PageResponse<OrderSummaryResponse>> getOrders(
            @AuthenticationPrincipal AuthMember authMember,
            @Parameter(description = "주문 상태")
            @RequestParam(required = false) List<OrderStatus> status,
            @Parameter(description = "조회 시작일 (yyyy-MM-dd)")
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @Parameter(description = "조회 종료일 (yyyy-MM-dd)")
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @ParameterObject Pageable pageable
    ) {
        return RsData.of("200-1", "주문 목록을 조회했습니다.",
                orderFacade.getOrders(authMember.memberId(), status, from, to, pageable));
    }

    @Operation(summary = "주문 상세", description = "주문 항목 스냅샷, 결제 남은 시간, 결제 내역, 배송지·배송 정보를 조회한다.")
    @GetMapping("/{orderId}")
    public RsData<OrderDetailResponse> getOrder(
            @AuthenticationPrincipal AuthMember authMember,
            @PathVariable Long orderId
    ) {
        return RsData.of("200-1", "주문 상세를 조회했습니다.",
                orderFacade.getOrderDetail(authMember.memberId(), orderId));
    }

    @Operation(summary = "주문 결제", description = "결제 대기상태이고 만료 전인 주문만 예치금 결제가 가능하다. "
            + "결제 결과를 바로 알 수 없으면 200-2(status: PAYING, 결제 확인 중)로 응답하고, 서버가 결과를 확인해 PAID·PAYMENT_FAILED로 바꾼다. "
            + "프론트는 주문 상세를 다시 조회해 상태를 확인한다.")
    @ApiResponse(responseCode = "200", description = "200-1 결제 완료 / 200-2 결제 확인 중(status: PAYING, paidAt·paymentId 없음)")
    @ApiResponse(responseCode = "402", description = "402-INSUFFICIENT_BALANCE 잔액 부족(data: 부족액·추천 충전액·남은 시간)")
    @ApiResponse(responseCode = "404", description = "404-ORDER_NOT_FOUND")
    @ApiResponse(responseCode = "409", description = "409-ORDER_EXPIRED / 409-ORDER_STATE_INVALID / 409-PRODUCT_NOT_ON_SALE / "
            + "409-COUPON_NOT_ACTIVE / 409-PAYMENT_IN_PROGRESS 결제 확인 중인 주문")
    @PostMapping("/{orderId}/payment")
    public RsData<OrderPayResponse> payOrder(
            @AuthenticationPrincipal AuthMember authMember,
            @PathVariable Long orderId
    ) {
        OrderPayResponse response = orderFacade.payOrder(authMember.memberId(), orderId);
        if (response.status() == OrderStatus.PAYING) {
            return RsData.of("200-2", "결제를 확인하고 있습니다. 잠시 후 주문 상태를 확인해 주세요.", response);
        }
        return RsData.of("200-1", "결제를 완료했습니다.", response);
    }

    @Operation(summary = "주문 취소", description = "결제 전(결제 대기·결제 실패) 주문만 전체 취소하고 재고를 복원한다.")
    @ApiResponse(responseCode = "200", description = "200-1 취소 완료")
    @ApiResponse(responseCode = "404", description = "404-ORDER_NOT_FOUND")
    @ApiResponse(responseCode = "409", description = "409-ORDER_NOT_CANCELABLE 결제 후이거나 이미 취소된 주문 / 409-PAYMENT_IN_PROGRESS 결제 확인 중인 주문")
    @PostMapping("/{orderId}/cancel")
    public RsData<OrderCancelResponse> cancelOrder(
            @AuthenticationPrincipal AuthMember authMember,
            @PathVariable Long orderId
    ) {
        return RsData.of("200-1", "주문을 취소했습니다.",
                orderFacade.cancelOrder(authMember.memberId(), orderId));
    }

    @Operation(summary = "구매 확정", description = "결제 완료(PAID) 주문을 구매자가 직접 확정한다. 배송지가 있는 주문은 배송 완료 뒤에만 확정할 수 있다. 확정되면 정산 후보가 만들어진다.")
    @ApiResponse(responseCode = "200", description = "200-1 구매 확정 완료")
    @ApiResponse(responseCode = "404", description = "404-ORDER_NOT_FOUND")
    @ApiResponse(responseCode = "409", description = "409-ORDER_NOT_CONFIRMABLE 결제 전·반품 요청 중·이미 확정된 주문 / 409-ORDER_NOT_DELIVERED 배송지가 있는 주문의 배송 완료 전")
    @PostMapping("/{orderId}/confirm")
    public RsData<OrderConfirmResponse> confirmOrder(
            @AuthenticationPrincipal AuthMember authMember,
            @PathVariable Long orderId
    ) {
        return RsData.of("200-1", "구매를 확정했습니다.",
                orderFacade.confirmOrder(authMember.memberId(), orderId));
    }

    @Operation(summary = "반품 요청", description = "결제 완료(PAID) 주문의 반품을 요청한다. 배송지가 있는 주문은 배송 완료 뒤에만, 구매 확정 전까지 요청할 수 있다"
            + "(배송 완료 7일이 지났어도 아직 확정 전이면 가능). 주문당 한 번, 주문 전체 단위이고 거절된 뒤에는 다시 요청할 수 없다. "
            + "사유 코드가 OTHER면 상세 사유(reason)가 필수다. 반품을 승인하면 쿠폰은 돌려주지 않는다.")
    @ApiResponse(responseCode = "200", description = "200-1 반품 요청 완료(status: RETURN_REQUESTED)")
    @ApiResponse(responseCode = "400", description = "400-VALIDATION_FAILED 사유 코드 누락, 상세 사유 300자 초과 / 400-INVALID_REQUEST 없는 사유 코드 / 400-RETURN_REASON_REQUIRED 기타(OTHER) 사유인데 상세 사유 없음")
    @ApiResponse(responseCode = "404", description = "404-ORDER_NOT_FOUND 없는 주문·다른 회원의 주문")
    @ApiResponse(responseCode = "409", description = "409-RETURN_ALREADY_REQUESTED 이미 반품을 요청한 주문(거절 후 포함) / "
            + "409-ORDER_STATE_INVALID 결제 완료(PAID)가 아닌 주문(결제 전·결제 중·구매 확정·취소) / 409-ORDER_NOT_DELIVERED 배송지가 있는 주문의 배송 완료 전")
    @PostMapping("/{orderId}/returns")
    public RsData<ReturnRequestResponse> requestReturn(
            @AuthenticationPrincipal AuthMember authMember,
            @PathVariable Long orderId,
            @Valid @RequestBody ReturnRequestRequest request
    ) {
        return RsData.of("200-1", "반품을 요청했습니다.",
                orderFacade.requestReturn(authMember.memberId(), orderId, request.reasonCode(), request.reason()));
    }
}
