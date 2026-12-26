package com.example.cowmjucraft.domain.order.controller.client;

import com.example.cowmjucraft.domain.order.dto.request.OrderCreateRequestDto;
import com.example.cowmjucraft.domain.order.dto.request.OrderFindEmailCodeRequestDto;
import com.example.cowmjucraft.domain.order.dto.request.OrderFindVerifyRequestDto;
import com.example.cowmjucraft.domain.order.dto.response.OrderFindVerifyResponseDto;
import jakarta.servlet.http.HttpServletRequest;
import com.example.cowmjucraft.domain.order.dto.request.OrderLookupRequestDto;
import com.example.cowmjucraft.domain.order.dto.request.OrderQuoteRequestDto;
import com.example.cowmjucraft.domain.order.dto.response.OrderCompletePageResponseDto;
import com.example.cowmjucraft.domain.order.dto.response.OrderCreateResponseDto;
import com.example.cowmjucraft.domain.order.dto.response.OrderDetailResponseDto;
import com.example.cowmjucraft.domain.order.dto.response.OrderLookupIdAvailabilityResponseDto;
import com.example.cowmjucraft.domain.order.dto.response.OrderQuoteResponseDto;
import com.example.cowmjucraft.global.response.ApiResult;
import org.springframework.http.ResponseEntity;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;

@Tag(name = "Order - Public", description = "비회원 주문 API")
public interface ClientOrderControllerDocs {

    @Operation(
            summary = "비회원 주문 생성",
            description = """
                    비회원 주문을 생성합니다.
                    - 입금자명(depositorName)은 필수입니다.
                    - 입금 기한(depositDeadline)은 익일 23:59:59로 설정됩니다.
                    - 재고는 주문 생성 시점에 차감됩니다. 재고가 부족하면 409(INSUFFICIENT_STOCK)로 거절됩니다.
                      입금 전에 취소되면 차감한 재고를 되돌립니다.
                    - 공동구매 상품의 달성 수량은 입금 확인(PAID) 시점에 늘어납니다.
                    - 첫 번째 상품의 프로젝트를 대표 프로젝트로 정하고 프로젝트별 주문 순번을 발급합니다.
                    - 응답의 viewToken은 이메일 링크 조회용 원본 토큰이며 DB에는 해시만 저장됩니다.
                    """,
            requestBody = @RequestBody(
                    required = true,
                    description = "비회원 주문 생성 요청",
                    content = @Content(
                            schema = @Schema(implementation = OrderCreateRequestDto.class),
                            examples = @ExampleObject(
                                    name = "order-create-request",
                                    value = """
                                            {
                                              "lookupId": "guest-mju-001",
                                              "password": "Pa$$w0rd!",
                                              "depositorName": "홍길동",
                                              "privacyAgreed": true,
                                              "refundAgreed": true,
                                              "cancelRiskAgreed": true,
                                              "items": [
                                                {
                                                  "projectItemId": 1,
                                                  "quantity": 2
                                                }
                                              ],
                                              "buyer": {
                                                "buyerType": "STUDENT",
                                                "campus": "SEOUL",
                                                "name": "홍길동",
                                                "departmentOrMajor": "컴퓨터공학과",
                                                "studentNo": "60123456",
                                                "phone": "010-1234-5678",
                                                "refundBank": "국민은행",
                                                "refundAccount": "123456-78-901234",
                                                "referralSource": "instagram",
                                                "email": "hong@example.com"
                                              },
                                              "fulfillment": {
                                                "method": "DELIVERY",
                                                "receiverName": "홍길동",
                                                "receiverPhone": "010-1234-5678",
                                                "infoConfirmed": true,
                                                "postalCode": "04524",
                                                "addressLine1": "서울시 중구 세종대로 110",
                                                "addressLine2": "101동 1001호",
                                                "deliveryMemo": "부재 시 문 앞에 놓아주세요"
                                              }
                                            }
                                            """
                            )
                    )
            )
    )
    @ApiResponses({
            @ApiResponse(
                    responseCode = "201",
                    description = "주문 생성 성공",
                    content = @Content(
                            schema = @Schema(implementation = ApiResult.class),
                            examples = @ExampleObject(
                                    name = "order-create-response",
                                    value = """
                                            {
                                              "resultType": "SUCCESS",
                                              "httpStatusCode": 201,
                                              "message": "성공적으로 생성하였습니다.",
                                              "data": {
                                                "orderId": 1,
                                                "orderNo": "P10-12-09041530-482731",
                                                "representativeProjectId": 10,
                                                "projectOrderNo": 12,
                                                "status": "PENDING_DEPOSIT",
                                                "totalAmount": 24000,
                                                "shippingFee": 0,
                                                "finalAmount": 24000,
                                                "depositDeadline": "2026-02-08T23:59:59",
                                                "lookupId": "guest-mju-001",
                                                "viewToken": "raw-view-token-string"
                                              }
                                            }
                                            """
                            )
                    )
            ),
            @ApiResponse(responseCode = "400", description = "요청 값 검증 실패"),
            @ApiResponse(responseCode = "404", description = "주문 상품을 찾을 수 없음"),
            @ApiResponse(responseCode = "409", description = "재고 부족 또는 상태 충돌")
    })
    ResponseEntity<ApiResult<OrderCreateResponseDto>> createOrder(OrderCreateRequestDto request);

    @Operation(
            summary = "주문 금액 사전 견적",
            description = "현재 상품 가격, 판매 상태, 재고와 배송 정책을 기준으로 주문 금액을 검증합니다. 재고는 차감하지 않습니다."
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "견적 성공"),
            @ApiResponse(responseCode = "400", description = "요청 값 검증 실패"),
            @ApiResponse(responseCode = "404", description = "상품 또는 주문 정책을 찾을 수 없음"),
            @ApiResponse(responseCode = "409", description = "판매 불가 또는 재고 부족")
    })
    ResponseEntity<ApiResult<OrderQuoteResponseDto>> quoteOrder(OrderQuoteRequestDto request);

    @Operation(
            summary = "조회 아이디 사용 가능 여부 확인",
            description = "주문 생성 전에 조회 아이디의 중복 여부를 확인합니다."
    )
    @ApiResponses({
            @ApiResponse(
                    responseCode = "200",
                    description = "확인 성공",
                    content = @Content(
                            schema = @Schema(implementation = ApiResult.class),
                            examples = @ExampleObject(
                                    name = "lookup-id-availability-response",
                                    value = """
                                            {
                                              "resultType": "SUCCESS",
                                              "httpStatusCode": 200,
                                              "message": "요청에 성공하였습니다.",
                                              "data": {
                                                "lookupId": "guest-mju-001",
                                                "available": true
                                              }
                                            }
                                            """
                            )
                    )
            ),
            @ApiResponse(responseCode = "400", description = "lookupId 누락 또는 공백")
    })
    ResponseEntity<ApiResult<OrderLookupIdAvailabilityResponseDto>> checkLookupIdAvailability(String lookupId);

    @Operation(
            summary = "이름·주문번호·전화번호 뒷 4자리로 주문 상세 조회",
            description = """
                    비회원 주문을 주문자 이름, 주문번호, 전화번호 뒷 4자리로 조회합니다.
                    - 셋 중 하나라도 맞지 않으면 사유를 구분하지 않고 404를 반환합니다.
                    - 주문번호는 대소문자를 구분하지 않으며, 예전 형식(P10-12-...)도 조회됩니다.
                    - 같은 IP에서 연속으로 틀리면 429를 반환합니다 (Retry-After 헤더 참고).
                    """
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "조회 성공"),
            @ApiResponse(responseCode = "422", description = "입력 형식 오류 (예: phoneLast4가 숫자 4자리가 아님)"),
            @ApiResponse(responseCode = "404", description = "일치하는 주문 없음"),
            @ApiResponse(responseCode = "429", description = "조회 실패 횟수 초과")
    })
    ResponseEntity<ApiResult<OrderDetailResponseDto>> lookupOrder(OrderLookupRequestDto request);

    @Operation(
            summary = "주문번호 찾기 — 인증 코드 발송",
            description = """
                    주문번호를 모를 때 쓰는 흐름의 첫 단계입니다. 입력한 이메일로 6자리 코드를 보냅니다.
                    - 그 이메일로 주문한 적이 있든 없든 항상 202를 반환합니다.
                    """
    )
    @ApiResponses({
            @ApiResponse(responseCode = "202", description = "발송 요청 접수"),
            @ApiResponse(responseCode = "429", description = "요청 횟수 초과")
    })
    ResponseEntity<ApiResult<Void>> sendOrderFindCode(OrderFindEmailCodeRequestDto request, HttpServletRequest httpRequest);

    @Operation(
            summary = "주문번호 찾기 — 인증 코드 확인",
            description = """
                    코드가 맞으면 그 이메일의 주문 목록과 임시 토큰을 돌려줍니다.
                    - 주문이 없으면 orders가 빈 배열입니다.
                    - 임시 토큰은 주문 상세를 열 때 X-Order-Find-Token 헤더에 넣습니다.
                    """
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "확인 성공"),
            @ApiResponse(responseCode = "401", description = "코드 불일치 또는 만료"),
            @ApiResponse(responseCode = "429", description = "실패 횟수 초과")
    })
    ResponseEntity<ApiResult<OrderFindVerifyResponseDto>> verifyOrderFindCode(OrderFindVerifyRequestDto request);

    @Operation(
            summary = "주문번호 찾기 — 목록에서 고른 주문 상세 조회",
            description = """
                    X-Order-Find-Token 헤더의 임시 토큰으로 주문 상세를 조회합니다.
                    - 토큰의 이메일로 주문한 것이 아니면 404를 반환합니다.
                    """
    )
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "조회 성공"),
            @ApiResponse(responseCode = "401", description = "토큰 없음·만료"),
            @ApiResponse(responseCode = "404", description = "일치하는 주문 없음")
    })
    ResponseEntity<ApiResult<OrderDetailResponseDto>> getOrderByFindToken(String findToken, String orderNo);

    @Operation(
            summary = "이메일 토큰으로 주문 상세 조회",
            description = """
                    이메일로 받은 조회 링크의 토큰으로 비회원 주문 상세를 조회합니다.
                    - 토큰이 없거나 공백이면 400 Bad Request
                    - 토큰이 유효하지 않으면 404 Not Found
                    - 토큰이 만료되면 410 Gone
                    """
    )
    @ApiResponses({
            @ApiResponse(
                    responseCode = "200",
                    description = "조회 성공",
                    content = @Content(
                            schema = @Schema(implementation = ApiResult.class),
                            examples = @ExampleObject(
                                    name = "order-view-by-token-response",
                                    value = """
                                            {
                                              "resultType": "SUCCESS",
                                              "httpStatusCode": 200,
                                              "message": "요청에 성공하였습니다.",
                                              "data": {
                                                "order": {
                                                  "orderNo": "P10-12-09041530-482731",
                                                  "representativeProjectId": 10,
                                                  "projectOrderNo": 12,
                                                  "status": "PENDING_DEPOSIT",
                                                  "totalAmount": 24000,
                                                  "shippingFee": 0,
                                                  "finalAmount": 24000,
                                                  "depositDeadline": "2026-02-08T23:59:59",
                                                  "createdAt": "2026-02-07T19:00:00"
                                                },
                                                "buyer": {
                                                  "name": "홍길동",
                                                  "phone": "010-1234-5678",
                                                  "email": "hong@example.com",
                                                  "buyerType": "STUDENT",
                                                  "campus": "SEOUL",
                                                  "departmentOrMajor": "컴퓨터공학과",
                                                  "studentNo": "60123456",
                                                  "refundBank": "국민은행",
                                                  "refundAccount": "123456-78-901234",
                                                  "referralSource": "instagram"
                                                },
                                                "fulfillment": {
                                                  "method": "DELIVERY",
                                                  "receiverName": "홍길동",
                                                  "receiverPhone": "010-1234-5678",
                                                  "addressLine1": "서울시 중구 세종대로 110",
                                                  "addressLine2": "101동 1001호",
                                                  "postalCode": "04524",
                                                  "deliveryMemo": "부재 시 문 앞에 놓아주세요"
                                                },
                                                "paymentInformation": "국민은행 123456-78-901234 / 예금주: 명지공방",
                                                "items": [
                                                  {
                                                    "projectItemId": 1,
                                                    "itemNameSnapshot": "후드티",
                                                    "quantity": 2,
                                                    "unitPrice": 12000,
                                                    "lineAmount": 24000
                                                  }
                                                ]
                                              }
                                            }
                                            """
                            )
                    )
            ),
            @ApiResponse(responseCode = "400", description = "token 누락 또는 공백"),
            @ApiResponse(responseCode = "404", description = "토큰 없음 또는 불일치"),
            @ApiResponse(responseCode = "410", description = "토큰 만료")
    })
    ResponseEntity<ApiResult<OrderDetailResponseDto>> viewOrderByToken(
            @Parameter(
                    name = "X-Order-View-Token",
                    in = ParameterIn.HEADER,
                    description = "이메일 링크 조회 토큰 (권장). 쿼리 파라미터보다 우선한다.",
                    example = "raw-view-token-string"
            )
            String headerToken,
            @Parameter(
                    name = "token",
                    in = ParameterIn.QUERY,
                    description = "이메일 링크 조회 토큰 (구버전 호환). 헤더가 없을 때만 사용된다.",
                    example = "raw-view-token-string"
            )
            String queryToken
    );

    @Operation(
            summary = "주문 완료 페이지 조회",
            description = "조회 토큰으로 주문 완료 페이지 정보를 조회합니다."
    )
    @ApiResponses({
            @ApiResponse(
                    responseCode = "200",
                    description = "주문 완료 페이지 조회 성공",
                    content = @Content(schema = @Schema(implementation = OrderCompletePageResponseDto.class))
            ),
            @ApiResponse(
                    responseCode = "400",
                    description = "조회 토큰이 누락되었습니다."
            ),
            @ApiResponse(
                    responseCode = "404",
                    description = "유효하지 않은 조회 링크이거나 주문 완료 페이지 설정이 존재하지 않습니다."
            ),
            @ApiResponse(
                    responseCode = "410",
                    description = "만료되었거나 폐기된 조회 링크입니다."
            )
    })
    ResponseEntity<ApiResult<OrderCompletePageResponseDto>> getOrderCompletePage(
            @Parameter(
                    name = "X-Order-View-Token",
                    in = ParameterIn.HEADER,
                    description = "주문 조회 토큰 (권장). 쿼리 파라미터보다 우선한다.",
                    example = "sample-order-view-token"
            )
            String headerToken,
            @Parameter(
                    name = "token",
                    in = ParameterIn.QUERY,
                    description = "주문 조회 토큰 (구버전 호환). 헤더가 없을 때만 사용된다.",
                    example = "sample-order-view-token"
            )
            String queryToken
    );
}
