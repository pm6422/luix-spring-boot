package com.luixtech.boot.web;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.webmvc.error.DefaultErrorAttributes;
import org.springframework.boot.webmvc.error.ErrorAttributes;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Auto-registers a default {@link LuixRestExceptionHandler} when no application-specific
 * {@link LuixRestExceptionHandler} subclass is defined, and gives all other errors the format of {@link ApiError}.
 */
@AutoConfiguration(beforeName = "org.springframework.boot.webmvc.autoconfigure.error.ErrorMvcAutoConfiguration")
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass(RestControllerAdvice.class)
@ConditionalOnProperty(prefix = "luix.web.exception-handler", name = "enabled", havingValue = "true", matchIfMissing = true)
public class LuixWebAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(LuixRestExceptionHandler.class)
    LuixRestExceptionHandler luixDefaultRestExceptionHandler() {
        return new DefaultLuixRestExceptionHandler();
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(DefaultErrorAttributes.class)
    static class ErrorAttributesConfiguration {

        @Bean
        @ConditionalOnMissingBean(ErrorAttributes.class)
        LuixErrorAttributes luixErrorAttributes() {
            return new LuixErrorAttributes();
        }
    }
}
