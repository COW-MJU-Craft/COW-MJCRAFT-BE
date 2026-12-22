package com.example.cowmjucraft.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.cowmjucraft.domain.customer.service.CustomerCodeMailSender;
import com.example.cowmjucraft.domain.item.entity.ItemSaleType;
import com.example.cowmjucraft.domain.item.entity.ItemStatus;
import com.example.cowmjucraft.domain.item.entity.ItemType;
import com.example.cowmjucraft.domain.item.entity.ProjectItem;
import com.example.cowmjucraft.domain.item.repository.ProjectItemRepository;
import com.example.cowmjucraft.domain.order.dto.request.OrderCreateBuyerRequestDto;
import com.example.cowmjucraft.domain.order.dto.request.OrderCreateFulfillmentRequestDto;
import com.example.cowmjucraft.domain.order.dto.request.OrderCreateItemRequestDto;
import com.example.cowmjucraft.domain.order.dto.request.OrderCreateRequestDto;
import com.example.cowmjucraft.domain.order.entity.OrderBuyerType;
import com.example.cowmjucraft.domain.order.entity.OrderCompletePage;
import com.example.cowmjucraft.domain.order.entity.OrderFulfillmentMethod;
import com.example.cowmjucraft.domain.order.entity.OrderPolicy;
import com.example.cowmjucraft.domain.order.repository.OrderCompletePageRepository;
import com.example.cowmjucraft.domain.order.repository.OrderPolicyRepository;
import com.example.cowmjucraft.domain.order.service.OrderCreateService;
import com.example.cowmjucraft.domain.project.entity.Project;
import com.example.cowmjucraft.domain.project.entity.ProjectCategory;
import com.example.cowmjucraft.domain.project.entity.ProjectStatus;
import com.example.cowmjucraft.domain.project.repository.ProjectRepository;
import com.jayway.jsonpath.JsonPath;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 이슈 #230 — 비회원 주문 조회의 두 가지 길을 HTTP 요청부터 DB까지 통째로 검증한다.
 */
@SpringBootTest(properties = "app.customer-code-pepper=test-only-pepper")
@AutoConfigureMockMvc
class GuestOrderLookupIntegrationTest {

    private static final String NOT_MATCHED = "일치하는 주문이 없어요.";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private OrderCreateService orderCreateService;
    @Autowired
    private OrderPolicyRepository orderPolicyRepository;
    @Autowired
    private OrderCompletePageRepository orderCompletePageRepository;
    @Autowired
    private ProjectRepository projectRepository;
    @Autowired
    private ProjectItemRepository projectItemRepository;

    @MockitoBean
    private CustomerCodeMailSender customerCodeMailSender;

    @BeforeEach
    void ensureSettings() {
        if (orderPolicyRepository.findFirstByOrderByIdAsc().isEmpty()) {
            orderPolicyRepository.save(new OrderPolicy(3000));
        }
        if (orderCompletePageRepository.findFirstByOrderByIdAsc().isEmpty()) {
            orderCompletePageRepository.save(new OrderCompletePage("제목", "설명", "국민 000-00-000000"));
        }
    }

    @Test
    void lookup_이름주문번호전화번호뒷4자리일치_주문상세200() throws Exception {
        // given — 주문번호는 새 형식으로 발급된다
        String orderNo = createOrder(uniqueEmail());
        assertThat(orderNo).matches("\\d{8}[a-km-np-z2-9]{6}");

        // when & then — 대문자로 입력해도, 이름에 공백이 있어도 조회된다
        mockMvc.perform(post("/api/orders/lookup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(lookupBody("홍 길동", orderNo.toUpperCase(), "5678")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.order.orderNo").value(orderNo))
                .andExpect(jsonPath("$.data.buyer.name").value("홍길동"))
                .andExpect(jsonPath("$.data.items[0].itemNameSnapshot").value("테스트 상품"));
    }

    @Test
    void lookup_하나라도틀리면_같은메시지로404() throws Exception {
        // given
        String orderNo = createOrder(uniqueEmail());

        // when & then — 전화번호·이름·주문번호 중 무엇이 틀렸는지 응답으로 구분할 수 없다
        for (String body : List.of(
                lookupBody("홍길동", orderNo, "0000"),
                lookupBody("김철수", orderNo, "5678"),
                lookupBody("홍길동", "20200101zzzzzz", "5678")
        )) {
            mockMvc.perform(post("/api/orders/lookup").contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.message").value(NOT_MATCHED));
        }
    }

    @Test
    void lookup_전화번호뒷자리가숫자4자리가아님_422() throws Exception {
        // given
        String orderNo = createOrder(uniqueEmail());

        // when & then — 형식 오류는 404가 아니라 요청 제한에 세지 않는 422다
        mockMvc.perform(post("/api/orders/lookup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(lookupBody("홍길동", orderNo, "56")))
                .andExpect(status().isUnprocessableEntity());
    }

    @Test
    void find_이메일코드확인후_목록과토큰으로상세를연다() throws Exception {
        // given — 주문할 때는 대문자가 섞인 이메일을 썼다
        String email = uniqueEmail();
        String orderNo = createOrder(email.replace("hong", "Hong"));

        // when — 코드 발송
        mockMvc.perform(post("/api/orders/find/email-code")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\"}"))
                .andExpect(status().isAccepted());
        ArgumentCaptor<String> code = ArgumentCaptor.forClass(String.class);
        verify(customerCodeMailSender).send(eq(email), code.capture());

        // then — 틀린 코드는 401
        String wrongCode = code.getValue().equals("000000") ? "111111" : "000000";
        mockMvc.perform(post("/api/orders/find/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(verifyBody(email, wrongCode)))
                .andExpect(status().isUnauthorized());

        // then — 맞는 코드는 주문 목록과 임시 토큰
        String verified = mockMvc.perform(post("/api/orders/find/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(verifyBody(email, code.getValue())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.expiresInSeconds").value(600))
                .andExpect(jsonPath("$.data.orders.length()").value(1))
                .andExpect(jsonPath("$.data.orders[0].orderNo").value(orderNo))
                .andExpect(jsonPath("$.data.orders[0].status").value("PENDING_DEPOSIT"))
                .andExpect(jsonPath("$.data.orders[0].itemSummary").value("테스트 상품"))
                .andReturn().getResponse().getContentAsString();
        String token = JsonPath.read(verified, "$.data.accessToken");

        // then — 토큰으로 상세 조회
        mockMvc.perform(get("/api/orders/find/{orderNo}", orderNo).header("X-Order-Find-Token", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.order.orderNo").value(orderNo));

        // then — 같은 코드는 한 번만 쓸 수 있다
        mockMvc.perform(post("/api/orders/find/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(verifyBody(email, code.getValue())))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void find_주문이없는이메일_코드발송은202이고목록은비어있다() throws Exception {
        // given
        String email = uniqueEmail();

        // when — 주문이 없어도 똑같이 202
        mockMvc.perform(post("/api/orders/find/email-code")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\"}"))
                .andExpect(status().isAccepted());
        ArgumentCaptor<String> code = ArgumentCaptor.forClass(String.class);
        verify(customerCodeMailSender).send(eq(email), code.capture());

        // then
        mockMvc.perform(post("/api/orders/find/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(verifyBody(email, code.getValue())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.orders.length()").value(0));
    }

    @Test
    void find_남의주문이나토큰없음_열리지않는다() throws Exception {
        // given — 다른 사람의 주문과, 내 이메일로 받은 토큰
        String othersOrderNo = createOrder(uniqueEmail());
        String myEmail = uniqueEmail();
        mockMvc.perform(post("/api/orders/find/email-code")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + myEmail + "\"}"))
                .andExpect(status().isAccepted());
        ArgumentCaptor<String> code = ArgumentCaptor.forClass(String.class);
        verify(customerCodeMailSender).send(eq(myEmail), code.capture());
        String verified = mockMvc.perform(post("/api/orders/find/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(verifyBody(myEmail, code.getValue())))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String myToken = JsonPath.read(verified, "$.data.accessToken");

        // when & then — 내 토큰으로 남의 주문은 404
        mockMvc.perform(get("/api/orders/find/{orderNo}", othersOrderNo).header("X-Order-Find-Token", myToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value(NOT_MATCHED));

        // when & then — 토큰이 없거나 변조되면 401
        mockMvc.perform(get("/api/orders/find/{orderNo}", othersOrderNo))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/orders/find/{orderNo}", othersOrderNo).header("X-Order-Find-Token", myToken + "x"))
                .andExpect(status().isUnauthorized());
    }

    private String uniqueEmail() {
        return "hong-" + UUID.randomUUID() + "@example.com";
    }

    private String lookupBody(String name, String orderNo, String last4) {
        return "{\"buyerName\":\"" + name + "\",\"orderNo\":\"" + orderNo + "\",\"phoneLast4\":\"" + last4 + "\"}";
    }

    private String verifyBody(String email, String code) {
        return "{\"email\":\"" + email + "\",\"code\":\"" + code + "\"}";
    }

    private String createOrder(String buyerEmail) {
        Project project = projectRepository.save(new Project(
                "테스트 프로젝트", "요약", "설명", "thumb.png", List.of(),
                LocalDate.now().plusDays(7), ProjectStatus.OPEN, ProjectCategory.GOODS
        ));
        ProjectItem item = projectItemRepository.save(new ProjectItem(
                project, "테스트 상품", "요약", "설명", 1000,
                ItemSaleType.NORMAL, ItemStatus.OPEN, ItemType.PHYSICAL, "thumb.png",
                null, null, null, 10
        ));
        return orderCreateService.createOrder(new OrderCreateRequestDto(
                null,
                null,
                "홍길동",
                true,
                true,
                true,
                List.of(new OrderCreateItemRequestDto(item.getId(), 1, null)),
                new OrderCreateBuyerRequestDto(
                        OrderBuyerType.EXTERNAL, null, "홍길동", null, null,
                        "010-1234-5678", "국민", "000-00-000000", null, buyerEmail
                ),
                new OrderCreateFulfillmentRequestDto(
                        OrderFulfillmentMethod.PICKUP, "홍길동", "010-1234-5678", true,
                        null, null, null, null
                )
        )).orderNo();
    }
}
