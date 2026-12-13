package com.ouctongpin.apiserver.risk;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.annotation.PreDestroy;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.server.ResponseStatusException;
import java.time.*;
import java.util.*;

@Service
public class CrisisAlertService {
    private final JdbcTemplate db;
    private final TransactionTemplate isolated;
    private final JdbcTemplate writer;
    private HikariDataSource writerPool;
    private final CrisisCipher cipher;
    private final Clock clock;
    @Autowired
    public CrisisAlertService(JdbcTemplate db, DataSourceProperties properties,
                              @Value("${privacy.anonymous-id-secret}") String secret) {
        this.db = db; this.cipher = new CrisisCipher(secret); this.clock = Clock.systemUTC();
        // A business transaction may already hold a connection. Use a bounded, separate
        // writer pool so concurrent REQUIRES_NEW inserts cannot starve the business pool.
        writerPool = properties.initializeDataSourceBuilder().type(HikariDataSource.class).build();
        writerPool.setPoolName("crisis-writer");
        writerPool.setMaximumPoolSize(4);
        writerPool.setMinimumIdle(0);
        writerPool.setConnectionTimeout(5000);
        writer = new JdbcTemplate(writerPool);
        writer.setQueryTimeout(5);
        isolated = new TransactionTemplate(new DataSourceTransactionManager(writerPool));
        isolated.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }
    CrisisAlertService(JdbcTemplate db, PlatformTransactionManager transactions, String secret, Clock clock) {
        this.db = db; this.cipher = new CrisisCipher(secret); this.clock = clock;
        this.writer = db;
        isolated = new TransactionTemplate(transactions);
        isolated.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }
    @PreDestroy public void close() { if (writerPool != null) writerPool.close(); }
    private LocalDateTime now() { return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.ofHours(8)); }
    static LocalDateTime databaseTime(Object value) {
        // MySQL DATETIME is LocalDateTime; H2 and older drivers may return Timestamp.
        if (value instanceof LocalDateTime local) return local;
        if (value instanceof java.sql.Timestamp timestamp) return timestamp.toLocalDateTime();
        throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "预警时间暂不可读");
    }
    private static List<Map<String,Object>> dated(List<Map<String,Object>> rows) {
        for (var row : rows) for (var field : row.entrySet()) {
            if (field.getValue() instanceof LocalDateTime || field.getValue() instanceof java.sql.Timestamp)
                field.setValue(databaseTime(field.getValue()).atOffset(ZoneOffset.ofHours(8)).toString());
        }
        return rows;
    }
    static void require(boolean ok, HttpStatus status, String message) {
        if (!ok) throw new ResponseStatusException(status, message);
    }
    /** Invoked before AI moderation; rejected content never needs a public business row. */
    public void observe(String text) {
        var identity = SecurityContextHolder.getContext().getAuthentication();
        if (identity == null || !(identity.getPrincipal() instanceof Long user)) return;
        var attributes = RequestContextHolder.getRequestAttributes();
        if (!(attributes instanceof ServletRequestAttributes request)) return;
        String path = request.getRequest().getRequestURI();
        String source = path.equals("/api/user/profile") ? "PROFILE"
                : path.equals("/api/match/needs") ? "NEED"
                : path.equals("/api/match/applications") ? "APPLICATION"
                : path.equals("/api/companion/status") ? "STATUS"
                : path.endsWith("/messages") ? "MESSAGE"
                : path.endsWith("/reviews") ? "REVIEW"
                : path.equals("/api/companion/tickets") ? "REPORT" : null;
        if (source != null) record(user, source, text);
    }
    public void record(long actor, String source, String text) {
        require(actor > 0 && source != null && Set.of("PROFILE", "NEED", "APPLICATION", "STATUS", "MESSAGE", "REVIEW", "REPORT").contains(source),
                HttpStatus.BAD_REQUEST, "预警来源无效");
        require(text != null && !text.isBlank() && text.codePointCount(0, text.length()) <= 2000,
                HttpStatus.BAD_REQUEST, "预警文本不超过2000字");
        var assessment = CrisisClassifier.assess(text);
        if (assessment.level() == 0) return;
        String key = cipher.fingerprint(actor + "\n" + source + "\n" + CrisisClassifier.VERSION + "\n"
                + clock.instant().truncatedTo(java.time.temporal.ChronoUnit.HOURS) + "\n" + text);
        LocalDateTime created = now();
        try {
            // Independent of the business transaction: a 422 rollback must not erase the alert.
            // Atomic upsert avoids MySQL duplicate-INSERT shared locks being upgraded
            // by competing UPDATEs. Retries change neither state nor original retention.
            isolated.executeWithoutResult(status -> writer.update(
                    "INSERT INTO crisis_alert(dedupe_key,actor_id,source,level,reason_codes,rule_version,body_cipher,body_expires_at,status,occurrences,created_at,last_seen_at) VALUES(?,?,?,?,?,?,?,?,'OPEN',1,?,?) "
                            + "ON DUPLICATE KEY UPDATE occurrences=LEAST(occurrences+1,9999),last_seen_at=?",
                    key, actor, source, assessment.level(), String.join(",", assessment.reasons()),
                    CrisisClassifier.VERSION, cipher.encrypt(text), created.plusHours(24),
                    created, created, created));
        } catch (DataAccessException | TransactionException e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "安全预警记录暂不可用，内容未提交");
        }
    }
    public List<Map<String,Object>> list(String status, Integer level) {
        require(status == null || Set.of("OPEN", "IN_REVIEW", "RESOLVED", "DISMISSED").contains(status), HttpStatus.BAD_REQUEST, "预警状态无效");
        require(level == null || level >= 1 && level <= 3, HttpStatus.BAD_REQUEST, "预警等级无效");
        String sql = "SELECT id,actor_id AS actorId,source,level,reason_codes AS reasonCodes,rule_version AS ruleVersion,status,occurrences,assigned_to AS assignedTo,created_at AS createdAt,last_seen_at AS lastSeenAt,body_expires_at AS bodyExpiresAt FROM crisis_alert WHERE 1=1";
        List<Object> args = new ArrayList<>();
        if (status != null) { sql += " AND status=?"; args.add(status); }
        if (level != null) { sql += " AND level=?"; args.add(level); }
        return dated(db.queryForList(sql + " ORDER BY level DESC,id DESC LIMIT 200", args.toArray()));
    }
    @Transactional
    public Map<String,Object> detail(long id, long admin) {
        var rows = db.queryForList("SELECT * FROM crisis_alert WHERE id=?", id);
        require(!rows.isEmpty(), HttpStatus.NOT_FOUND, "预警工单不存在");
        var row = rows.get(0);
        var expiry = databaseTime(row.get("body_expires_at"));
        boolean expired = !expiry.isAfter(now()) || row.get("body_cipher") == null;
        String text = null;
        if (!expired) {
            try { text = cipher.decrypt((String)row.get("body_cipher")); }
            catch (IllegalStateException e) { throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "预警原文暂不可读"); }
        }
        db.update("INSERT INTO crisis_alert_audit(alert_id,admin_id,action,note,created_at) VALUES(?,?,'VIEW','',?)", id, admin, now());
        Map<String,Object> result = new LinkedHashMap<>();
        result.put("id", id); result.put("text", text); result.put("bodyExpired", expired);
        result.put("audit", dated(db.queryForList("SELECT admin_id AS adminId,action,note,created_at AS createdAt FROM crisis_alert_audit WHERE alert_id=? ORDER BY id DESC LIMIT 100", id)));
        return result;
    }
    @Transactional
    public void act(long id, long admin, String action, String note) {
        require(action != null && Set.of("CLAIM", "RESOLVE", "DISMISS").contains(action), HttpStatus.BAD_REQUEST, "请选择领取、结案或排除");
        require(note != null && !note.isBlank() && note.codePointCount(0,note.length()) <= 500, HttpStatus.BAD_REQUEST, "请填写1至500字复核说明");
        var rows = db.queryForList("SELECT status,assigned_to FROM crisis_alert WHERE id=? FOR UPDATE", id);
        require(!rows.isEmpty(), HttpStatus.NOT_FOUND, "预警工单不存在");
        var row = rows.get(0);
        if (action.equals("CLAIM")) {
            require(row.get("status").equals("OPEN"), HttpStatus.CONFLICT, "工单已被领取或处理");
            db.update("UPDATE crisis_alert SET status='IN_REVIEW',assigned_to=? WHERE id=?", admin, id);
        } else {
            require(row.get("status").equals("IN_REVIEW"), HttpStatus.CONFLICT, "请先领取未处理工单");
            require(((Number)row.get("assigned_to")).longValue() == admin, HttpStatus.FORBIDDEN, "仅领取人可提交复核结论");
            db.update("UPDATE crisis_alert SET status=?,resolved_at=? WHERE id=?", action.equals("RESOLVE") ? "RESOLVED" : "DISMISSED", now(), id);
        }
        db.update("INSERT INTO crisis_alert_audit(alert_id,admin_id,action,note,created_at) VALUES(?,?,?,?,?)", id, admin, action, note.trim(), now());
    }
    @Scheduled(fixedDelay = 60000)
    @Transactional
    public void expire() {
        LocalDateTime current = now();
        db.update("UPDATE crisis_alert SET body_cipher=NULL WHERE body_expires_at<=? AND body_cipher IS NOT NULL", current);
        db.update("DELETE FROM crisis_alert_audit WHERE alert_id IN (SELECT id FROM crisis_alert WHERE created_at<?)", current.minusDays(30));
        db.update("DELETE FROM crisis_alert WHERE created_at<?", current.minusDays(30));
    }
}
