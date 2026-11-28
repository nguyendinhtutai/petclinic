package vn.petclinic.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.ConstraintViolationException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.stereotype.Component;
import org.springframework.validation.BindException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.web.util.UrlPathHelper;

record ApiError(String error, String message) {}

class ApiException extends RuntimeException {
    final int status;
    final String code;

    ApiException(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    static ApiException invalid(String message) {
        return new ApiException(400, "VALIDATION_ERROR", message);
    }

    static ApiException missing(String message) {
        return new ApiException(404, "NOT_FOUND", message);
    }
}

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class ApiKeyFilter extends OncePerRequestFilter {
    private final byte[] expected;
    private final ObjectMapper json;

    ApiKeyFilter(@Value("${clinic.api-key}") String key, ObjectMapper json) {
        if (key.isBlank()) throw new IllegalArgumentException("API_KEY phải có giá trị");
        this.expected = key.getBytes(StandardCharsets.UTF_8);
        this.json = json;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = path(request);
        if (path.startsWith("/api/public/")) return true;
        return !(path.equals("/api") || path.startsWith("/api/"));
    }

    private String path(HttpServletRequest request) {
        String path = request.getServletPath();
        return path.isEmpty() ? UrlPathHelper.defaultInstance.getPathWithinApplication(request) : path;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        response.setHeader("Cache-Control", "no-store");
        String path = path(request);
        boolean publicAuthGet = request.getMethod().equals("GET") && path.equals("/api/auth/config");
        boolean publicAuthPost = request.getMethod().equals("POST")
                && java.util.Set.of("/api/auth/login", "/api/auth/register", "/api/auth/google", "/api/auth/google/link",
                "/api/auth/password-reset", "/api/auth/password-reset/complete").contains(path);
        if (publicAuthGet || publicAuthPost) {
            chain.doFilter(request, response);
            return;
        }
        String provided = request.getHeader("X-API-Key");
        String workspace = request.getHeader(WorkspaceContext.HEADER);
        if (provided != null && WorkspaceContext.valid(workspace)
                && request.getMethod().equals("GET") && path.matches("/api/pets/id/[0-9]+")
                && MessageDigest.isEqual(WorkspaceContext.key(expected, workspace).getBytes(StandardCharsets.UTF_8),
                provided.getBytes(StandardCharsets.UTF_8))) {
            WorkspaceContext.enter(workspace);
            try {
                chain.doFilter(request, response);
            } finally {
                WorkspaceContext.clear();
            }
            return;
        }
        if (provided != null && MessageDigest.isEqual(expected, provided.getBytes(StandardCharsets.UTF_8))) {
            chain.doFilter(request, response);
            return;
        }
        var session = ClinicSession.current(request);
        if (provided != null || session == null) {
            reject(response, 401, "UNAUTHORIZED", "Vui lòng đăng nhập hoặc cung cấp khóa API hợp lệ.");
            return;
        }
        boolean sessionEndpoint = path.equals("/api/auth/session") || path.equals("/api/auth/logout");
        if (!sessionEndpoint && (!session.approved() || (session.role() == ClinicRole.CUSTOMER
                && !path.startsWith("/api/customer/")))) {
            reject(response, 403, "FORBIDDEN", "Tài khoản không có quyền truy cập chức năng này.");
            return;
        }
        if (session.role() == ClinicRole.SHOP && !session.administrator() && !WorkspaceContext.valid(session.workspaceKey())) {
            reject(response, 403, "WORKSPACE_REQUIRED", "Khu quản lý shop chưa sẵn sàng.");
            return;
        }
        if (!request.getMethod().equals("GET") && !request.getMethod().equals("HEAD")
                && !session.acceptsCsrfToken(request.getHeader("X-CSRF-Token"))) {
            reject(response, 403, "FORBIDDEN", "Không xác minh được yêu cầu của phiên đăng nhập.");
            return;
        }
        if (session.workspaceKey() != null) WorkspaceContext.enter(session.workspaceKey());
        try {
            chain.doFilter(request, response);
        } finally {
            WorkspaceContext.clear();
        }
    }

    private void reject(HttpServletResponse response, int status, String code, String message) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        json.writeValue(response.getOutputStream(), new ApiError(code, message));
    }
}

@RestControllerAdvice
class ApiAdvice {
    private static final Logger LOG = LoggerFactory.getLogger(ApiAdvice.class);

    @ExceptionHandler(ApiException.class)
    ResponseEntity<ApiError> applicationError(ApiException error) {
        return ResponseEntity.status(error.status).contentType(MediaType.APPLICATION_JSON).body(new ApiError(error.code, error.getMessage()));
    }

    @ExceptionHandler({BindException.class, ConstraintViolationException.class, HttpMessageNotReadableException.class,
            ServletRequestBindingException.class, MethodArgumentTypeMismatchException.class,
            org.springframework.web.HttpMediaTypeNotSupportedException.class})
    ResponseEntity<ApiError> validation(Exception error) {
        return applicationError(ApiException.invalid("Dữ liệu gửi lên không hợp lệ."));
    }

    @ExceptionHandler({NoResourceFoundException.class, NoHandlerFoundException.class})
    ResponseEntity<ApiError> missing(Exception error) {
        return applicationError(ApiException.missing("Không tìm thấy đường dẫn."));
    }

    @ExceptionHandler(org.springframework.web.ErrorResponseException.class)
    ResponseEntity<ApiError> framework(org.springframework.web.ErrorResponseException error) {
        return ResponseEntity.status(error.getStatusCode()).contentType(MediaType.APPLICATION_JSON)
                .body(new ApiError("VALIDATION_ERROR", "Yêu cầu không hợp lệ."));
    }

    @ExceptionHandler(org.springframework.web.HttpRequestMethodNotSupportedException.class)
    ResponseEntity<ApiError> method(Exception error) {
        return applicationError(ApiException.invalid("Phương thức HTTP không được hỗ trợ."));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ApiError> unexpected(Exception error) {
        LOG.error("Lỗi xử lý yêu cầu", error);
        return ResponseEntity.internalServerError().contentType(MediaType.APPLICATION_JSON).body(new ApiError("INTERNAL_ERROR", "Lỗi xử lý yêu cầu."));
    }
}
