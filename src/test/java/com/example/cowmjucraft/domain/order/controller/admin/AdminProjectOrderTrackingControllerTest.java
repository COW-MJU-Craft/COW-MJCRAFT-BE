package com.example.cowmjucraft.domain.order.controller.admin;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.cowmjucraft.domain.order.dto.response.AdminOrderTrackingInformationResponseDto;
import com.example.cowmjucraft.domain.order.dto.response.AdminOrderTrackingUploadFailureReason;
import com.example.cowmjucraft.domain.order.dto.response.AdminOrderTrackingUploadResponseDto;
import com.example.cowmjucraft.domain.order.service.AdminOrderTrackingInformationService;
import com.example.cowmjucraft.domain.order.service.AdminOrderTrackingUploadService;
import com.example.cowmjucraft.global.exception.GlobalExceptionHandler;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

@ExtendWith(MockitoExtension.class)
class AdminProjectOrderTrackingControllerTest {

    @Mock
    private AdminOrderTrackingInformationService service;
    @Mock
    private AdminOrderTrackingUploadService uploadService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.standaloneSetup(new AdminProjectOrderTrackingController(service, uploadService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void updateTrackingInformation_운송장정보입력_수정결과반환() throws Exception {
        // given
        given(service.updateTrackingInformation(1L, 10L, "CJ대한통운 1234"))
                .willReturn(new AdminOrderTrackingInformationResponseDto(10L, "CJ대한통운 1234"));

        // when & then
        mockMvc.perform(put("/api/admin/projects/1/orders/10/tracking-information")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"trackingInformation":"CJ대한통운 1234"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.trackingInformation").value("CJ대한통운 1234"));
    }

    @Test
    void uploadTrackingInformation_엑셀파일업로드_처리결과반환() throws Exception {
        // given
        byte[] content = {1, 2, 3};
        given(uploadService.upload(eq(1L), any(byte[].class)))
                .willReturn(new AdminOrderTrackingUploadResponseDto(
                        2,
                        1,
                        1,
                        List.of(new AdminOrderTrackingUploadResponseDto.Failure(
                                4,
                                "ord-11",
                                AdminOrderTrackingUploadFailureReason.INVALID_STATUS,
                                AdminOrderTrackingUploadFailureReason.INVALID_STATUS.getMessage()
                        ))
                ));

        // when & then
        mockMvc.perform(multipart("/api/admin/projects/1/orders/tracking-information/upload")
                        .file(new MockMultipartFile("file", "orders.xlsx", null, content)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.successCount").value(2))
                .andExpect(jsonPath("$.data.skippedCount").value(1))
                .andExpect(jsonPath("$.data.failures[0].rowNumber").value(4))
                .andExpect(jsonPath("$.data.failures[0].reason").value("INVALID_STATUS"));
    }

    @Test
    void uploadTrackingInformation_파일없음_400반환() throws Exception {
        // when & then
        mockMvc.perform(multipart("/api/admin/projects/1/orders/tracking-information/upload"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.resultType").value("FAIL"));
        verifyNoInteractions(uploadService);
    }
}
