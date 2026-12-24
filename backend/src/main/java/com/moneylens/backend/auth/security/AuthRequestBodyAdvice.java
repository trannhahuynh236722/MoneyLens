package com.moneylens.backend.auth.security;

import com.moneylens.backend.auth.AuthController;
import com.moneylens.backend.auth.dto.GoogleLoginRequest;
import com.moneylens.backend.auth.dto.LoginRequest;
import com.moneylens.backend.auth.dto.LogoutRequest;
import com.moneylens.backend.auth.dto.RefreshRequest;
import com.moneylens.backend.auth.dto.RegisterRequest;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Type;
import org.springframework.core.MethodParameter;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter;

/** Bounds both declared-length and streaming bodies before JSON deserialization. */
@ControllerAdvice(assignableTypes = AuthController.class)
public class AuthRequestBodyAdvice extends RequestBodyAdviceAdapter {
    public static final int MAX_BODY_BYTES = 8192;

    @Override
    public boolean supports(MethodParameter parameter, Type targetType,
            Class<? extends HttpMessageConverter<?>> converterType) {
        return targetType == LoginRequest.class
                || targetType == RegisterRequest.class
                || targetType == RefreshRequest.class
                || targetType == LogoutRequest.class
                || targetType == GoogleLoginRequest.class;
    }

    @Override
    public HttpInputMessage beforeBodyRead(HttpInputMessage message, MethodParameter parameter,
            Type targetType, Class<? extends HttpMessageConverter<?>> converterType) throws IOException {
        if (message.getHeaders().getContentLength() > MAX_BODY_BYTES) {
            throw oversized();
        }
        // Read at most limit+1 bytes, including when Content-Length is absent or inaccurate.
        byte[] body = message.getBody().readNBytes(MAX_BODY_BYTES + 1);
        if (body.length > MAX_BODY_BYTES) {
            throw oversized();
        }
        return new HttpInputMessage() {
            @Override
            public InputStream getBody() { return new ByteArrayInputStream(body); }
            @Override
            public HttpHeaders getHeaders() { return message.getHeaders(); }
        };
    }

    private static ResponseStatusException oversized() {
        // Oversized auth input remains a validation error under the existing API contract.
        return new ResponseStatusException(HttpStatus.BAD_REQUEST);
    }
}
