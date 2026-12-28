package local.lgtm.backend.execution;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Refuses oversized bodies before they are read into memory. Requests without a
 * Content-Length (chunked uploads) are refused too, because their size is unknown.
 */
@Component
public class RequestSizeFilter extends OncePerRequestFilter {

    private final Limits limits;

    public RequestSizeFilter(Limits limits) {
        this.limits = limits;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !"POST".equals(request.getMethod()) || !request.getRequestURI().startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long length = request.getContentLengthLong();
        if (length < 0) {
            reject(response, HttpServletResponse.SC_LENGTH_REQUIRED, "Length Required",
                    "send a Content-Length header");
        } else if (length > limits.requestBytes()) {
            reject(response, 413, "Content Too Large",
                    "request body is larger than " + limits.requestBytes() + " bytes");
        } else {
            chain.doFilter(request, response);
        }
    }

    private static void reject(HttpServletResponse response, int status, String title, String detail)
            throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.getWriter().write(
                "{\"title\":\"" + title + "\",\"status\":" + status + ",\"detail\":\"" + detail + "\"}");
    }
}
