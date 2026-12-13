package com.yourco.ivr.studio;

import com.yourco.ivr.api.*;
import java.util.*;
import javax.servlet.http.*;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.*;
import org.springframework.web.servlet.config.annotation.*;

@Configuration
@RequiredArgsConstructor
public class StaffAccess implements WebMvcConfigurer, HandlerInterceptor {
    private final Accounts accounts;
    private final RuntimeConfirmation runtime;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/api/**");
    }

    @Override
    public boolean preHandle(HttpServletRequest req, HttpServletResponse res, Object handler)
            throws Exception {
        res.setHeader("Cache-Control", "no-store");
        if (runtime.readerOnly())
            return error(res, 403, "Use the publishing instance to manage policies.");
        boolean read = "GET".equals(req.getMethod()) || "HEAD".equals(req.getMethod());
        // Studio is same-origin only. Require a non-simple header even on sign-in and setup.
        if (!read
                && (!"1".equals(req.getHeader("X-IVR-Studio"))
                        || "cross-site".equals(req.getHeader("Sec-Fetch-Site"))))
            return error(res, 403, "Use the Studio application.");
        if (!(handler instanceof HandlerMethod)) return error(res, 403, "Unsupported route.");
        HandlerMethod method = (HandlerMethod) handler;
        Class<?> type = method.getBeanType();
        if (type == StaffController.class
                && Arrays.asList("session", "setup", "register", "login", "logout")
                        .contains(method.getMethod().getName())) return true;
        Member m = accounts.current(req);
        if (m == null) return error(res, 401, "Sign in to continue.");
        String expected = req.getHeader("X-Studio-Actor");
        if (expected != null && !expected.equals(m.getEmail()))
            return error(res, 401, "The signed-in account changed.");
        req.setAttribute("member", m);
        if (type == StaffController.class || type == PolicyStudioController.class) return true;
        Map<?, ?> vars =
                (Map<?, ?>) req.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        String brand = vars == null ? null : (String) vars.get("brandId");
        if (type == BrandController.class) {
            if (!read && !"validate".equals(method.getMethod().getName()))
                return error(res, 403, "Submit policy changes through Studio.");
            if (m.technical()) return true;
        } else if (type == RiskFactorController.class) {
            String id = req.getParameter("brandId");
            if (id == null || m.allows(id)) return true;
        } else if (type == LookupServiceController.class && m.technical() && read) return true;
        else if (type == TransferPoliciesController.class && (m.admin() || m.technical() && read))
            return true;
        else if (type == SessionAdminController.class && m.technical()) return true;
        return error(res, 403, "Access not granted.");
    }

    private boolean error(HttpServletResponse res, int status, String text) throws Exception {
        res.setStatus(status);
        res.setContentType("application/json");
        res.getWriter().write("{\"message\":\"" + text + "\"}");
        return false;
    }
}
