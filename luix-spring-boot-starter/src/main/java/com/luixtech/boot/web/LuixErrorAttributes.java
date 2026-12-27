package com.luixtech.boot.web;

import org.springframework.boot.web.error.ErrorAttributeOptions;
import org.springframework.boot.webmvc.error.DefaultErrorAttributes;
import org.springframework.http.HttpStatus;
import org.springframework.web.context.request.WebRequest;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Gives errors that no exception handler answered the format of {@link ApiError}, without details of the cause.
 */
public class LuixErrorAttributes extends DefaultErrorAttributes {

    @Override
    public Map<String, Object> getErrorAttributes(WebRequest webRequest, ErrorAttributeOptions options) {
        Object code = super.getErrorAttributes(webRequest, options).get("status");
        HttpStatus status = code instanceof Integer value ? HttpStatus.resolve(value) : null;
        Map<String, Object> attributes = new LinkedHashMap<>();
        if (status == null || status == HttpStatus.INTERNAL_SERVER_ERROR) {
            attributes.put("error", "INTERNAL_ERROR");
            attributes.put("message", "Internal server error");
        } else {
            attributes.put("error", status.name());
            attributes.put("message", status.getReasonPhrase());
        }
        return attributes;
    }
}
