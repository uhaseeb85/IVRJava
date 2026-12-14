package com.yourco.ivr.studio;

import static com.yourco.ivr.studio.Member.allow;

import java.util.*;
import javax.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/staff")
@RequiredArgsConstructor
public class StaffController {
    private final Accounts accounts;
    private final Journal journal;

    @Value("${studio.environment:Local}")
    private String environment;

    @GetMapping("/session")
    public Map<String, Object> session(HttpServletRequest req) {
        Map<String, Object> result = new HashMap<>();
        result.put("member", accounts.current(req));
        result.put("setup", accounts.empty());
        result.put("keyRequired", accounts.requiresKey());
        result.put("verification", accounts.mailEnabled());
        result.put("environment", environment);
        return result;
    }

    @PostMapping("/setup")
    public Member setup(@RequestBody Accounts.Form form, HttpServletRequest req) throws Exception {
        accounts.register(form, true, req);
        return accounts.login(form, req);
    }

    @PostMapping("/register")
    public void register(@RequestBody Accounts.Form form, HttpServletRequest req) throws Exception {
        accounts.register(form, false, req);
    }

    @PostMapping("/login")
    public Member login(@RequestBody Accounts.Form form, HttpServletRequest req) {
        return accounts.login(form, req);
    }

    @PostMapping("/logout")
    public void logout(HttpServletRequest req) {
        if (req.getSession(false) != null) req.getSession(false).invalidate();
    }

    @GetMapping("/users")
    public List<Member> users(@RequestAttribute("member") Member m) {
        allow(m.manages());
        return accounts.members(
                m.admin()
                        ? " ORDER BY status DESC,email"
                        : " WHERE status='PENDING' ORDER BY email");
    }

    @PostMapping("/users/{operation}")
    public void decide(
            @RequestAttribute("member") Member m,
            @PathVariable String operation,
            @RequestBody Accounts.Form form) {
        accounts.manage(m, operation, form);
    }

    @GetMapping("/activity")
    public List<Map<String, Object>> activity(
            @RequestAttribute("member") Member m,
            @RequestParam(defaultValue = "false") boolean inbox) {
        List<Map<String, Object>> rows = journal.activity(m, inbox);
        if (!m.admin() && !inbox) rows.removeIf(r -> r.get("brand") == null);
        return rows;
    }

    @PostMapping("/seen/{id}")
    public void seen(
            @RequestAttribute("member") Member m,
            @PathVariable long id,
            @RequestParam(defaultValue = "false") boolean only) {
        journal.seen(m, id, only);
    }
}
