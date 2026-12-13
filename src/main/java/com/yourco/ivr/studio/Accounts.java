package com.yourco.ivr.studio;

import static com.yourco.ivr.studio.Member.allow;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import javax.servlet.http.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class Accounts {
    private final JdbcTemplate db;
    private final JavaMailSender mail;
    private final String sender, key;
    private final Journal journal;
    private final Pbkdf2PasswordEncoder passwords = new Pbkdf2PasswordEncoder("", 16, 600000, 256);

    public Accounts(
            JdbcTemplate db,
            ObjectProvider<JavaMailSender> mail,
            Journal journal,
            @Value("${studio.mail-from:}") String sender,
            @Value("${studio.bootstrap-key:}") String key) {
        this.db = db;
        this.mail = mail.getIfAvailable();
        this.journal = journal;
        this.sender = sender;
        this.key = key;
        passwords.setAlgorithm(
                Pbkdf2PasswordEncoder.SecretKeyFactoryAlgorithm.PBKDF2WithHmacSHA256);
    }

    public static class Form {
        public String email = "",
                name = "",
                password = "",
                department = "",
                reason = "",
                key = "",
                code = "",
                note = "",
                role = "BUSINESS";
        public List<String> brands = new ArrayList<>();
        public boolean delegate, verified;
    }

    public boolean empty() {
        return db.queryForObject("SELECT COUNT(*) FROM studio_user", Integer.class) == 0;
    }

    public boolean mailEnabled() {
        return mail != null && !sender.isEmpty();
    }

    public boolean requiresKey() {
        return !key.isEmpty();
    }

    public Member current(HttpServletRequest req) {
        HttpSession session = req.getSession(false);
        if (session == null || session.getAttribute("staff") == null) return null;
        Member m = find((String) session.getAttribute("staff"));
        if (m == null
                || !"ACTIVE".equals(m.getStatus())
                || !Objects.equals(session.getAttribute("generation"), m.getGeneration())) {
            session.invalidate();
            return null;
        }
        return m;
    }

    public Member find(String email) {
        return members(" WHERE email=?", email).stream().findFirst().orElse(null);
    }

    public List<Member> members(String where, Object... args) {
        return db.query(
                "SELECT email,name,department,role,status,brands,reason,decision,delegate,generation FROM studio_user"
                        + where,
                (r, i) ->
                        new Member(
                                r.getString(1),
                                r.getString(2),
                                r.getString(3),
                                r.getString(4),
                                r.getString(5),
                                r.getString(6).isEmpty()
                                        ? Collections.emptyList()
                                        : Arrays.asList(r.getString(6).split(",")),
                                r.getString(7),
                                r.getString(8),
                                r.getBoolean(9),
                                r.getInt(10)),
                args);
    }

    public void grantCreatedBrand(Member m, String brand) {
        if (!m.technical()) {
            Set<String> ids = new LinkedHashSet<>(find(m.getEmail()).getBrands());
            ids.add(brand);
            db.update(
                    "UPDATE studio_user SET brands=? WHERE email=?",
                    String.join(",", ids),
                    m.getEmail());
        }
    }

    private String ids(Form f) {
        check(
                f.brands != null
                        && f.brands.stream()
                                .allMatch(s -> s != null && s.matches("[a-zA-Z0-9_-]{1,100}")),
                "Check the brand IDs.");
        return String.join(",", new LinkedHashSet<>(f.brands));
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new IllegalArgumentException(message);
    }

    private static String email(Form f) {
        String value = f.email == null ? "" : f.email.trim().toLowerCase(Locale.ROOT);
        check(
                value.length() <= 254 && value.matches("[a-z0-9._%+~-]+@[a-z0-9.-]+[.][a-z]{2,}"),
                "Enter a valid work email.");
        return value;
    }

    @Transactional
    public void register(Form f, boolean setup, HttpServletRequest req) throws Exception {
        if (setup) {
            allow(empty());
            if (requiresKey())
                allow(
                        f.key != null
                                && MessageDigest.isEqual(
                                        key.getBytes(StandardCharsets.UTF_8),
                                        f.key.getBytes(StandardCharsets.UTF_8)));
            else
                allow(
                        InetAddress.getByName(req.getRemoteAddr()).isLoopbackAddress()
                                && req.getHeader("X-Forwarded-For") == null);
        } else check(!empty(), "Set up the administrator first.");
        String id = email(f);
        check(
                f.password != null && f.password.length() >= 12 && f.password.length() <= 256,
                "Use a password of 12 to 256 characters.");
        check(
                f.name != null
                        && !f.name.trim().isEmpty()
                        && f.name.length() <= 100
                        && f.department != null
                        && f.reason != null
                        && (setup || !f.department.trim().isEmpty() && !f.reason.trim().isEmpty()),
                "Include your name, department and reason for access.");
        check(
                find(id) == null,
                "This address is already registered. Sign in to check your request.");
        String code = !setup && mailEnabled() ? UUID.randomUUID().toString() : null;
        String status = setup ? "ACTIVE" : code == null ? "PENDING" : "VERIFY";
        int inserted =
                db.update(
                        "INSERT INTO studio_user(email,name,department,role,status,brands,reason,password_hash,verification_hash,expires) "
                                + "SELECT ?,?,?,?,?,?,?,?,?,? WHERE ?=0 OR NOT EXISTS(SELECT 1 FROM studio_user)",
                        id,
                        f.name.trim(),
                        f.department,
                        setup ? "ADMIN" : "BUSINESS",
                        status,
                        setup ? "" : ids(f),
                        f.reason,
                        passwords.encode(f.password),
                        code == null ? null : passwords.encode(code),
                        System.currentTimeMillis() + 1800000,
                        setup ? 1 : 0);
        allow(inserted == 1);
        if (code != null) send(id, code);
        journal.access(find(id), setup ? "SETUP" : "REGISTER", id, status);
    }

    private void send(String id, String code) {
        SimpleMailMessage msg = new SimpleMailMessage();
        msg.setFrom(sender);
        msg.setTo(id);
        msg.setSubject("Verify your IVR Studio email");
        msg.setText("Enter this verification code in Studio within 30 minutes.\n" + code);
        try {
            mail.send(msg);
        } catch (MailException ex) {
            throw new IllegalArgumentException(
                    "Verification email could not be sent. Contact your administrator.");
        }
    }

    @Transactional(noRollbackFor = LoginFailure.class)
    public Member login(Form f, HttpServletRequest req) {
        String id = email(f);
        Member m = find(id);
        if (m == null || f.password == null || f.password.length() > 256) throw new LoginFailure();
        Map<String, Object> row = db.queryForMap("SELECT * FROM studio_user WHERE email=?", id);
        long now = System.currentTimeMillis();
        if (((Number) row.get("retry_after")).longValue() > now) throw new LoginFailure();
        if (!passwords.matches(f.password, (String) row.get("password_hash"))) {
            db.update(
                    "UPDATE studio_user SET failures=(failures+1)%6,retry_after=CASE WHEN failures>=5 THEN ? ELSE 0 END WHERE email=?",
                    now + 60000, id);
            throw new LoginFailure();
        }
        db.update("UPDATE studio_user SET failures=0,retry_after=0 WHERE email=?", id);
        if ("VERIFY".equals(m.getStatus())) {
            if ("resend".equals(f.code)) {
                check(mailEnabled(), "Contact your administrator.");
                String code = UUID.randomUUID().toString();
                send(id, code);
                db.update(
                        "UPDATE studio_user SET verification_hash=?,expires=? WHERE email=?",
                        passwords.encode(code),
                        now + 1800000,
                        id);
            } else if (f.code != null && !f.code.isEmpty()) {
                check(
                        ((Number) row.get("expires")).longValue() > now
                                && passwords.matches(f.code, (String) row.get("verification_hash")),
                        "Check your verification code or request another.");
                db.update(
                        "UPDATE studio_user SET status='PENDING',verification_hash=NULL WHERE email=?",
                        id);
                m = find(id);
                journal.access(m, "VERIFIED", id, "Pending approval");
            }
        }
        if ("REJECTED".equals(m.getStatus()) && f.reason != null && !f.reason.trim().isEmpty()) {
            db.update(
                    "UPDATE studio_user SET status='PENDING',reason=?,brands=?,decision=NULL WHERE email=?",
                    f.reason,
                    ids(f),
                    id);
            m = find(id);
            journal.access(m, "REAPPLY", id, f.reason);
        }
        if ("ACTIVE".equals(m.getStatus())) {
            if (req.getSession(false) != null) req.getSession(false).invalidate();
            HttpSession session = req.getSession(true);
            session.setAttribute("staff", id);
            session.setAttribute("generation", m.getGeneration());
        }
        return m;
    }

    public static class LoginFailure extends IllegalArgumentException {
        LoginFailure() {
            super("Sign-in failed. Check your details or try again in a minute.");
        }
    }

    @Transactional
    public void manage(Member actor, String action, Form f) {
        String id = email(f);
        Member target = find(id);
        allow(actor.manages() && target != null && !actor.getEmail().equals(id));
        boolean pending = "PENDING".equals(target.getStatus());
        allow(actor.admin() || pending && "BUSINESS".equals(f.role) && !f.delegate);
        check(
                Arrays.asList("BUSINESS", "ADMIN", "DEVELOPER").contains(f.role),
                "Choose a valid role.");
        String status;
        switch (action) {
            case "approve":
                allow(pending);
                check(f.verified, "Confirm the identity and requested access before approval.");
                status = "ACTIVE";
                break;
            case "reject":
                allow(pending);
                check(
                        f.note != null && !f.note.trim().isEmpty(),
                        "Explain why access was declined.");
                status = "REJECTED";
                break;
            case "update":
                allow(actor.admin() && "ACTIVE".equals(target.getStatus()));
                status = "ACTIVE";
                break;
            case "disable":
                allow(actor.admin() && "ACTIVE".equals(target.getStatus()));
                status = "DISABLED";
                break;
            case "enable":
                allow(actor.admin() && "DISABLED".equals(target.getStatus()));
                status = "ACTIVE";
                break;
            default:
                throw new IllegalArgumentException("Unknown account action.");
        }
        boolean edit = action.equals("approve") || action.equals("update");
        String role = edit ? f.role : target.getRole();
        String brands = edit ? ids(f) : String.join(",", target.getBrands());
        boolean delegate = edit ? f.delegate && "DEVELOPER".equals(role) : target.isDelegate();
        allow(
                db.update(
                                "UPDATE studio_user SET role=?,delegate=?,brands=?,status=?,decision=?,generation=generation+1 WHERE email=? AND generation=?",
                                role,
                                delegate ? 1 : 0,
                                brands,
                                status,
                                f.note,
                                id,
                                target.getGeneration())
                        == 1);
        journal.access(
                actor,
                action.toUpperCase(Locale.ROOT),
                id,
                role + " · " + brands + (delegate ? " · delegated approver" : "") + " · " + f.note);
    }
}
