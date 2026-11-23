package com.bizgent.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import com.bizgent.service.FileStorage;

import lombok.RequiredArgsConstructor;

@Configuration
@RequiredArgsConstructor
public class WebConfig implements WebMvcConfigurer {

    private final LoginCheckInterceptor loginCheckInterceptor;
    private final FileStorage fileStorage;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(loginCheckInterceptor)
                .addPathPatterns("/**")
                .excludePathPatterns("/assets/**", "/images/**", "/videos/**", "/css/**", "/js/**", "/uploads/**", "/favicon.ico", "/error",
                        "/api/auth/**"); // 가입 화면의 이메일 확인은 로그인 여부와 상관없이 쓴다
    }

    /** 업로드한 이미지를 /uploads/** 경로로 보여준다. */
    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/uploads/**")
                .addResourceLocations(fileStorage.getRoot().toUri().toString() + "/");
    }
}
