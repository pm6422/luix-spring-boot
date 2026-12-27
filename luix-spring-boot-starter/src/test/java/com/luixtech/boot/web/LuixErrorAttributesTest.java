package com.luixtech.boot.web;

import jakarta.servlet.RequestDispatcher;
import org.junit.jupiter.api.Test;
import org.springframework.boot.web.error.ErrorAttributeOptions;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.ServletWebRequest;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class LuixErrorAttributesTest {

    @Test
    void usesTheFormatOfApiErrorWithoutDetails() {
        assertThat(attributes(500)).isEqualTo(Map.of("error", "INTERNAL_ERROR", "message", "Internal server error"));
        assertThat(attributes(404)).isEqualTo(Map.of("error", "NOT_FOUND", "message", "Not Found"));
    }

    private static Map<String, Object> attributes(int status) {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(RequestDispatcher.ERROR_STATUS_CODE, status);
        request.setAttribute(RequestDispatcher.ERROR_EXCEPTION, new IllegalStateException("relation app_user does not exist"));
        return new LuixErrorAttributes().getErrorAttributes(new ServletWebRequest(request), ErrorAttributeOptions.defaults());
    }
}
