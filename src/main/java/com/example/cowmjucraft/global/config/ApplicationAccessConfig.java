package com.example.cowmjucraft.global.config;

import com.example.cowmjucraft.domain.recruit.controller.admin.ApplicationAccessController;
import com.example.cowmjucraft.domain.recruit.controller.admin.ApplicationAdminController;
import com.example.cowmjucraft.domain.recruit.exception.RecruitErrorType;
import com.example.cowmjucraft.domain.recruit.exception.RecruitException;
import com.example.cowmjucraft.domain.recruit.service.admin.ApplicationAccessService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
@RequiredArgsConstructor
public class ApplicationAccessConfig implements WebMvcConfigurer, HandlerInterceptor {

    public static final String ACCESS_HEADER = "X-Application-Access";
    private final ApplicationAccessService applicationAccessService;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this);
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod method)) return true;
        boolean application = ApplicationAdminController.class.isAssignableFrom(method.getBeanType());
        boolean unlock = ApplicationAccessController.class.isAssignableFrom(method.getBeanType());
        if (!application && !unlock) return true;

        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated() || authentication.getAuthorities().stream()
                .noneMatch(authority -> "ROLE_ADMIN".equals(authority.getAuthority()))) {
            throw new RecruitException(RecruitErrorType.APPLICATION_ACCESS_REQUIRED);
        }
        // URL 대신 실제 핸들러를 기준으로 검사해 경로 표기 차이나 새 지원서 메서드로 우회하지 못하게 한다.
        if (application) applicationAccessService.requireAccess(
                request.getHeader(HttpHeaders.AUTHORIZATION), request.getHeader(ACCESS_HEADER));
        return true;
    }
}
