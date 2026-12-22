package com.example.cowmjucraft.domain.recruit.controller.admin;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.example.cowmjucraft.domain.recruit.service.admin.ApplicationAccessService;
import com.example.cowmjucraft.domain.recruit.service.admin.ApplicationAdminService;
import com.example.cowmjucraft.global.config.ApplicationAccessConfig;
import com.example.cowmjucraft.global.config.jwt.JwtAuthenticationFilter;
import com.example.cowmjucraft.global.config.jwt.JwtProperties;
import com.example.cowmjucraft.global.config.jwt.JwtTokenProvider;
import com.example.cowmjucraft.global.exception.GlobalExceptionHandler;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class ApplicationAccessControllerTest {

    private static final String PIN = "recruit test!29";
    private ApplicationAccessService accessService;
    private ApplicationAdminService applicationService;
    private MockMvc mvc;
    private String authorization;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        JwtProperties properties = new JwtProperties();
        properties.setSecret(Base64.getUrlEncoder().withoutPadding()
                .encodeToString("application-access-controller-test-secret".getBytes(StandardCharsets.UTF_8)));
        properties.setAccessExpirationSeconds(3600);
        properties.setRefreshExpirationSeconds(7200);
        var jwt = new JwtTokenProvider(properties);
        authorization = "Bearer " + jwt.generateAdminAccessToken("admin");
        accessService = new ApplicationAccessService(PIN + "\n", properties);
        applicationService = mock(ApplicationAdminService.class);
        mvc = MockMvcBuilders.standaloneSetup(
                        new ApplicationAdminController(applicationService), new ApplicationAccessController(accessService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(new JwtAuthenticationFilter(jwt))
                .addInterceptors(new ApplicationAccessConfig(accessService))
                .build();
    }

    @AfterEach
    void tearDown() { SecurityContextHolder.clearContext(); }

    private List<MockHttpServletRequestBuilder> protectedRequests() {
        return List.of(
                get("/api/admin/forms/1/applications"),
                get("/api/admin/forms/1/applications/2"),
                put("/api/admin/applications/2/result").contentType(MediaType.APPLICATION_JSON).content("{\"resultStatus\":\"PASS\"}"),
                delete("/api/admin/applications/2")
        );
    }

    @Test
    void applicationApi_관리자로그인만있으면_모든지원서API차단() throws Exception {
        // given & when & then
        for (var request : protectedRequests()) mvc.perform(request.header(HttpHeaders.AUTHORIZATION, authorization))
                .andExpect(status().isForbidden())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
        verifyNoInteractions(applicationService);
    }

    @Test
    void applicationApi_정상열람토큰_목록상세수정삭제허용() throws Exception {
        // given
        String grant = accessService.unlock(PIN, authorization).token();
        // when & then
        for (var request : protectedRequests()) mvc.perform(request
                        .header(HttpHeaders.AUTHORIZATION, authorization)
                        .header(ApplicationAccessConfig.ACCESS_HEADER, grant))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
        verify(applicationService).getApplicationsByFormId(1L);
        verify(applicationService).getApplication(1L, 2L);
        verify(applicationService).deleteApplication(2L);
    }

    @Test
    void applicationApi_열람토큰만있고로그인이없으면_차단() throws Exception {
        // given
        String grant = accessService.unlock(PIN, authorization).token();
        // when & then
        mvc.perform(get("/api/admin/forms/1/applications").header(ApplicationAccessConfig.ACCESS_HEADER, grant))
                .andExpect(status().isForbidden());
        verifyNoInteractions(applicationService);
    }

    @Test
    void unlock_정상PIN_열람토큰발급과캐시차단() throws Exception {
        // given & when & then
        mvc.perform(post("/api/admin/application-access")
                        .header(HttpHeaders.AUTHORIZATION, authorization)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"pin\":\"" + PIN + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.token").isString())
                .andExpect(jsonPath("$.data.expiresAt").isString())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
    }

    @Test
    void unlock_잘못된PIN과과다시도_403과429반환() throws Exception {
        // given & when & then
        for (int index = 0; index < 6; index++) mvc.perform(post("/api/admin/application-access")
                        .header(HttpHeaders.AUTHORIZATION, authorization)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"pin\":\"999999\"}"))
                .andExpect(index < 5 ? status().isForbidden() : status().isTooManyRequests());
    }

    @Test
    void unlock_비로그인이나빈비밀번호_발급거부() throws Exception {
        // given & when & then
        mvc.perform(post("/api/admin/application-access")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"pin\":\"" + PIN + "\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/admin/application-access")
                        .header(HttpHeaders.AUTHORIZATION, authorization)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"pin\":\"   \"}"))
                .andExpect(status().isUnprocessableEntity());
    }
}
