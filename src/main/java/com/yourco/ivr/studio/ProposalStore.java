package com.yourco.ivr.studio;

import com.yourco.ivr.policy.PolicyWorkspaceService.Conflict;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ProposalStore {
    private final JdbcTemplate db;
    private final Journal journal;
    private final Accounts accounts;

    public Proposal load(String id, String brand) {
        List<String> rows =
                db.queryForList(
                        "SELECT document FROM studio_request WHERE id=? AND brand=?",
                        String.class,
                        id,
                        brand);
        if (rows.isEmpty()) throw new IllegalArgumentException("Change request unavailable.");
        return journal.read(rows.get(0), Proposal.class);
    }

    public List<Proposal> all(Member member) {
        return db
                .query(
                        "SELECT brand,document FROM studio_request ORDER BY rowid DESC",
                        (rs, i) ->
                                member.allows(rs.getString(1))
                                        ? journal.read(rs.getString(2), Proposal.class)
                                        : null)
                .stream()
                .filter(Objects::nonNull)
                .collect(Collectors.toList());
    }

    public boolean reserved(String brand) {
        return db.queryForObject(
                        "SELECT count(*) FROM studio_request WHERE brand=? COLLATE NOCASE",
                        Integer.class,
                        brand)
                > 0;
    }

    /**
     * Removes an in-progress request permanently. The journal entries are kept as an audit
     * trail, so the discard itself stays visible in activity and history feeds.
     */
    @Transactional
    public void discard(Proposal proposal, Member member, String note) {
        journal.append(
                member,
                "DISCARD",
                proposal.brand,
                proposal.id,
                proposal.revision,
                note == null ? "" : note,
                null);
        db.update("DELETE FROM studio_seen WHERE request_id=?", proposal.id);
        db.update("DELETE FROM studio_request WHERE id=? AND brand=?", proposal.id, proposal.brand);
    }

    @Transactional
    public void record(
            Proposal proposal,
            Member member,
            String action,
            String note,
            boolean changed,
            Object tests) {
        record(proposal, member, action, note, changed, tests, null);
    }

    @Transactional
    public void record(
            Proposal proposal,
            Member member,
            String action,
            String note,
            boolean changed,
            Object tests,
            String thread) {
        int old = proposal.revision++;
        if (changed) {
            proposal.content = proposal.revision;
            proposal.editor = member.getEmail();
            proposal.technical = null;
            proposal.business = null;
        }
        proposal.updated = Instant.now().toString();
        if (old == 0) {
            if (proposal.base == 0) accounts.grantCreatedBrand(member, proposal.brand);
            db.update(
                    "INSERT INTO studio_request(id,brand,revision,document) VALUES(?,?,?,?)",
                    proposal.id,
                    proposal.brand,
                    proposal.revision,
                    journal.json(proposal));
        } else if (db.update(
                        "UPDATE studio_request SET revision=?,document=? WHERE id=? AND revision=?",
                        proposal.revision,
                        journal.json(proposal),
                        proposal.id,
                        old)
                != 1) throw new Conflict("Request changed. Reload before continuing.");
        Map<String, Object> data = new LinkedHashMap<>();
        if (changed) {
            data.put("policy", proposal.policy);
            data.put("scenarios", proposal.scenarios);
        }
        data.put("content", proposal.content);
        data.put("status", proposal.status);
        if (tests != null) data.put("tests", tests);
        if (thread != null) data.put("thread", thread);
        journal.append(member, action, proposal.brand, proposal.id, proposal.revision, note, data);
    }

    public List<Map<String, Object>> history(String id) {
        List<Map<String, Object>> rows =
                db.queryForList(
                        "SELECT actor,role,occurred,action,revision,note,snapshot FROM studio_event WHERE request_id=? ORDER BY id DESC",
                        id);
        for (Map<String, Object> row : rows)
            row.put("snapshot", journal.read((String) row.get("snapshot"), Map.class));
        return rows;
    }

    public Integer seen(String id, Member member) {
        return db.queryForObject(
                "SELECT max(revision) FROM studio_seen WHERE request_id=? AND email=?",
                Integer.class,
                id,
                member.getEmail());
    }

    public void mark(Proposal proposal, Member member) {
        db.update(
                "INSERT OR REPLACE INTO studio_seen(request_id,email,revision) VALUES(?,?,?)",
                proposal.id,
                member.getEmail(),
                proposal.content);
    }
}
