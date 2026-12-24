package com.ouctongpin.apiserver.companion;

import com.ouctongpin.apiserver.auth.config.CallerIdentity;
import com.ouctongpin.apiserver.common.Result;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import java.security.Principal;
import java.time.LocalDateTime;
import java.util.*;

/**
 * Minimal human disposition surface. Short-text moderation is performed by the
 * algo service before persistence; this controller only handles disputes that
 * a model cannot adjudicate (reports, no-show claims, crisis follow-up) and
 * exposes structured evidence instead of raw chat transcripts.
 * SecurityConfig requires the server-side ADMIN allowlist for every route here.
 */
@RestController @RequestMapping("/api/admin/companion")
public class OperationsController {
    private final JdbcTemplate db;
    private final CompanionService companion;
    public OperationsController(JdbcTemplate db, CompanionService companion){this.db=db;this.companion=companion;}
    private int count(String sql,Object... args){return db.queryForObject(sql,Integer.class,args);}

    /** Only actionable backlog and closed-loop counts; no vanity growth metrics. */
    @GetMapping("/summary") public Object summary(){
        LocalDateTime weekAgo=LocalDateTime.now().minusDays(7);
        int reports=count("SELECT COUNT(*) FROM companion_ticket WHERE status='OPEN' AND type='REPORT'");
        int disputes=count("SELECT COUNT(*) FROM companion_ticket WHERE status='OPEN' AND type='DISPUTE'");
        int crisis=count("SELECT COUNT(*) FROM crisis_alert WHERE status IN ('OPEN','IN_REVIEW')");
        int closed7d=count("SELECT COUNT(*) FROM companion_ticket WHERE status IN ('RESOLVED','DISMISSED') AND resolved_at>=?",weekAgo)
                +count("SELECT COUNT(*) FROM crisis_alert WHERE status IN ('RESOLVED','DISMISSED') AND resolved_at>=?",weekAgo);
        return Result.ok(Map.of("reports",reports,"disputes",disputes,"crisis",crisis,"closed7d",closed7d));
    }

    /** Reading machine-moderated content here would invite duplicate human review. */
    @GetMapping("/items") public Object items(@RequestParam String type){
        String sql=switch(type){
            case "REPORT","DISPUTE" -> "SELECT id,reporter_id AS userId,object_type AS title,object_id AS objectId,"
                    + "reason AS content,status,resolution,created_at AS createdAt,resolved_at AS resolvedAt "
                    + "FROM companion_ticket WHERE type='"+type+"' ORDER BY CASE WHEN status='OPEN' THEN 0 ELSE 1 END, id DESC LIMIT 200";
            case "AUDIT" -> "SELECT id,admin_id AS userId,object_type AS title,object_id AS objectId,"
                    + "action,reason AS content,created_at AS createdAt FROM companion_audit ORDER BY id DESC LIMIT 200";
            default -> throw new org.springframework.web.server.ResponseStatusException(HttpStatus.BAD_REQUEST,"仅支持举报、纠纷与处置日志");};
        return Result.ok(db.queryForList(sql));
    }

    /** Structured evidence only: never returns companion_message bodies to an administrator. */
    @GetMapping("/tickets/{id}") public Object ticketContext(@PathVariable long id) {
        var rows=db.queryForList("SELECT * FROM companion_ticket WHERE id=?",id);
        CompanionService.require(!rows.isEmpty(),HttpStatus.NOT_FOUND,"工单不存在");
        var ticket=rows.get(0);
        long objectId=((Number)ticket.get("object_id")).longValue();
        Map<String,Object> context=new LinkedHashMap<>();
        switch((String)ticket.get("object_type")) {
            case "CONVERSATION" -> {
                context.put("participants",db.queryForList("SELECT u.id AS userId,u.nickname,COALESCE(c.score,80) AS creditScore "
                        + "FROM users u JOIN companion_conversation conv ON u.id=conv.user_low OR u.id=conv.user_high "
                        + "LEFT JOIN user_credit c ON c.user_id=u.id WHERE conv.id=? ORDER BY u.id",objectId));
                context.put("attendance",db.queryForList("SELECT u.nickname,a.confirmed_at AS confirmedAt "
                        + "FROM companion_attendance a JOIN users u ON u.id=a.user_id WHERE a.conversation_id=? ORDER BY a.confirmed_at",objectId));
                context.put("creditEvents",db.queryForList("SELECT u.nickname,e.kind,e.delta,e.score_after AS scoreAfter,e.created_at AS createdAt "
                        + "FROM credit_event e JOIN users u ON u.id=e.user_id JOIN companion_conversation conv "
                        + "ON e.user_id IN (conv.user_low,conv.user_high) WHERE conv.id=? ORDER BY e.id DESC LIMIT 20",objectId));
                context.put("ticketHistory",db.queryForList("SELECT type,status,reason,created_at AS createdAt "
                        + "FROM companion_ticket WHERE object_type='CONVERSATION' AND object_id=? ORDER BY id DESC LIMIT 20",objectId));
                context.put("conversation",db.queryForList("SELECT c.id,c.created_at AS createdAt,"
                        + "(SELECT MAX(created_at) FROM companion_message m WHERE m.conversation_id=c.id) AS lastMessageAt "
                        + "FROM companion_conversation c WHERE c.id=?",objectId));
            }
            case "NEED" -> context.put("content",db.queryForList("SELECT scene,status,deleted FROM buddy_demand WHERE id=?",objectId));
            case "STATUS" -> context.put("content",db.queryForList("SELECT mood,expires_at AS expiresAt FROM user_status WHERE user_id=? AND expires_at>CURRENT_TIMESTAMP",objectId));
            default -> CompanionService.require(false,HttpStatus.BAD_REQUEST,"未知工单对象");
        }
        return Result.ok(context);
    }

    public record ActionInput(String type,long id,String action,String reason){}
    @PostMapping("/actions") @Transactional public Object action(@RequestBody ActionInput body,Principal p){
        CompanionService.require(body.type()!=null && body.action()!=null,HttpStatus.BAD_REQUEST,"请选择对象和处置动作");
        CompanionService.require(body.reason()!=null && !body.reason().isBlank() && body.reason().length()<=500,HttpStatus.BAD_REQUEST,"请填写处置原因（不超过500字）");
        int changed=0;
        if(Set.of("REPORT","DISPUTE").contains(body.type())){
            CompanionService.require(Set.of("RESOLVE","DISMISS","NO_SHOW").contains(body.action()),HttpStatus.BAD_REQUEST,"请选择结案或驳回");
            if("NO_SHOW".equals(body.action())) {
                CompanionService.require("DISPUTE".equals(body.type()),HttpStatus.BAD_REQUEST,"仅履约纠纷可核实失约");
                companion.noShow(body.id(),body.reason());changed=1;
            } else changed=db.update("UPDATE companion_ticket SET status=?,resolution=?,resolved_at=CURRENT_TIMESTAMP WHERE id=? AND type=? AND status='OPEN'",
                body.action().equals("RESOLVE")?"RESOLVED":"DISMISSED",body.reason(),body.id(),body.type());
        }else CompanionService.require(false,HttpStatus.BAD_REQUEST,"对象不可处置");
        CompanionService.require(changed==1,HttpStatus.CONFLICT,"对象已处理、状态未变化或不存在");
        db.update("INSERT INTO companion_audit(admin_id,object_type,object_id,action,reason,created_at) VALUES(?,?,?,?,?,CURRENT_TIMESTAMP)",
            CallerIdentity.require(p),body.type(),body.id(),body.action(),body.reason());
        return Result.ok(Map.of("changed",changed));
    }
}
