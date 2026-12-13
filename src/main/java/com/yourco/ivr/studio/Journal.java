package com.yourco.ivr.studio;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class Journal {
    private final JdbcTemplate db;
    private final ObjectMapper mapper;

    public String json(Object data) {
        try {
            return mapper.writeValueAsString(data);
        } catch (Exception e) {
            throw new IllegalStateException("Cannot serialize review data", e);
        }
    }

    public <T> T read(String value, Class<T> type) {
        try {
            return mapper.readValue(value, type);
        } catch (Exception e) {
            throw new IllegalStateException("Cannot read review data", e);
        }
    }

    public void access(Member member, String action, String address, String note) {
        append(member, action, null, null, 0, address + " · " + note, null);
    }

    public void append(
            Member member,
            String action,
            String brand,
            String request,
            int revision,
            String note,
            Object snapshot) {
        db.update(
                "INSERT INTO studio_event(occurred,actor,role,action,brand,request_id,revision,note,snapshot) VALUES(?,?,?,?,?,?,?,?,?)",
                Instant.now().toString(),
                member.getEmail(),
                member.getRole(),
                action,
                brand,
                request,
                revision,
                note,
                snapshot == null ? null : json(snapshot));
        if ("SAVE".equals(action)) return;
        String audience =
                brand == null
                        ? "(role='ADMIN' OR delegate=1)"
                        : "(role IN ('ADMIN','DEVELOPER') OR instr(','||brands||',',','||?||',')>0)";
        db.update(
                "INSERT INTO studio_notice(event_id,email) SELECT (SELECT MAX(id) FROM studio_event), email FROM studio_user "
                        + "WHERE status='ACTIVE' AND email<>? AND "
                        + audience,
                brand == null
                        ? new Object[] {member.getEmail()}
                        : new Object[] {member.getEmail(), brand});
    }

    public List<Map<String, Object>> activity(Member member, boolean notices) {
        String query =
                "SELECT e.id,occurred,actor,role,action,brand,request_id AS ticket,revision,note,"
                        + "CASE WHEN action='COMMENT' THEN snapshot END AS comment_snapshot"
                        + (notices
                                ? ",seen FROM studio_event e JOIN studio_notice n ON n.event_id=e.id WHERE n.email=?"
                                : " FROM studio_event e")
                        + " ORDER BY e.id DESC";
        List<Map<String, Object>> rows =
                notices ? db.queryForList(query, member.getEmail()) : db.queryForList(query);
        rows.removeIf(
                row ->
                        row.get("brand") == null
                                ? !member.manages()
                                : !member.allows((String) row.get("brand")));
        // Older comment events still open their request's discussion list.
        for (Map<String, Object> row : rows) {
            String snapshot = (String) row.remove("comment_snapshot");
            if (snapshot != null) row.put("thread", read(snapshot, Map.class).get("thread"));
        }
        return rows;
    }

    public void seen(Member member, long id, boolean only) {
        if (only)
            db.update(
                    "UPDATE studio_notice SET seen=1 WHERE email=? AND event_id=?",
                    member.getEmail(),
                    id);
        else
            db.update(
                    "UPDATE studio_notice SET seen=1 WHERE email=? AND event_id<=?",
                    member.getEmail(),
                    id);
    }
}
