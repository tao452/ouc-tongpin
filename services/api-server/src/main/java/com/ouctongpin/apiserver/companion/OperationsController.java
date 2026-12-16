package com.ouctongpin.apiserver.companion;

import com.ouctongpin.apiserver.auth.config.CallerIdentity;
import com.ouctongpin.apiserver.common.Result;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.data.redis.core.StringRedisTemplate;
import java.security.Principal;
import java.util.*;

/** SecurityConfig requires the server-side ADMIN allowlist for every route here. */
@RestController @RequestMapping("/api/admin/companion")
public class OperationsController {
    private final JdbcTemplate db;
    private final StringRedisTemplate redis;
    private final CompanionService companion;
    public OperationsController(JdbcTemplate db,StringRedisTemplate redis,CompanionService companion){this.db=db;this.redis=redis;this.companion=companion;}
    private int count(String sql){return db.queryForObject(sql,Integer.class);}
    @GetMapping("/summary") public Object summary(){
        int matches = count("SELECT COUNT(*) FROM companion_conversation");
        int attended = count("SELECT COUNT(*) FROM credit_event WHERE kind='ATTENDANCE'") / 2;
        double fulfillmentRate = matches == 0 ? 0.0 : Math.round(attended * 10000.0 / matches) / 100.0;
        return Result.ok(Map.of(
        "needs",count("SELECT COUNT(*) FROM buddy_demand WHERE deleted=0 AND status='OPEN'"),
        "applications",count("SELECT COUNT(*) FROM match_application WHERE deleted=0"),
        "matches",matches,
        "reports",count("SELECT COUNT(*) FROM companion_ticket WHERE status='OPEN' AND type='REPORT'"),
        "disputes",count("SELECT COUNT(*) FROM companion_ticket WHERE status='OPEN' AND type='DISPUTE'"),
        "attended",attended,
        "fulfillmentRate",fulfillmentRate));
    }
    @GetMapping("/items") public Object items(@RequestParam String type){
        String sql=switch(type){
            case "NEED" -> "SELECT id,user_id AS userId,scene AS title,remark AS content,status,deleted,created_at AS createdAt FROM buddy_demand ORDER BY id DESC LIMIT 200";
            case "APPLICATION" -> "SELECT id,applicant_user_id AS userId,source AS title,context AS content,status,deleted,created_at AS createdAt FROM match_application ORDER BY id DESC LIMIT 200";
            case "STATUS" -> "SELECT user_id AS id,user_id AS userId,mood AS title,text AS content,expires_at AS expiresAt FROM user_status WHERE expires_at>CURRENT_TIMESTAMP ORDER BY created_at DESC LIMIT 200";
            case "REPORT","DISPUTE" -> "SELECT id,reporter_id AS userId,object_type AS title,object_id AS objectId,reason AS content,status,resolution,created_at AS createdAt FROM companion_ticket WHERE type='"+type+"' ORDER BY id DESC LIMIT 200";
            case "CREDIT" -> "SELECT u.id,u.nickname AS title,COALESCE(c.score,80) AS score FROM users u LEFT JOIN user_credit c ON c.user_id=u.id WHERE u.deleted=0 ORDER BY u.id LIMIT 200";
            case "AUDIT" -> "SELECT id,admin_id AS userId,object_type AS title,object_id AS objectId,action,reason AS content,created_at AS createdAt FROM companion_audit ORDER BY id DESC LIMIT 200";
            default -> throw new org.springframework.web.server.ResponseStatusException(HttpStatus.BAD_REQUEST,"未知审核类型");};
        return Result.ok(db.queryForList(sql));
    }
    @GetMapping("/tickets/{id}") public Object ticketContext(@PathVariable long id) {
        var rows=db.queryForList("SELECT * FROM companion_ticket WHERE id=?",id);
        CompanionService.require(!rows.isEmpty(),HttpStatus.NOT_FOUND,"工单不存在");
        var ticket=rows.get(0);
        long objectId=((Number)ticket.get("object_id")).longValue();
        Map<String,Object> context=new LinkedHashMap<>();
        switch((String)ticket.get("object_type")) {
            case "CONVERSATION" -> {
                context.put("participants",db.queryForList("SELECT u.id AS userId,u.nickname FROM users u JOIN companion_conversation c ON u.id=c.user_low OR u.id=c.user_high WHERE c.id=?",objectId));
                context.put("attendance",db.queryForList("SELECT u.nickname,a.confirmed_at AS confirmedAt FROM companion_attendance a JOIN users u ON u.id=a.user_id WHERE a.conversation_id=?",objectId));
                var messages=db.queryForList("SELECT u.nickname,m.content,m.created_at AS createdAt FROM companion_message m JOIN users u ON u.id=m.sender_id WHERE m.conversation_id=? ORDER BY m.id DESC LIMIT 50",objectId);
                Collections.reverse(messages);context.put("messages",messages);
            }
            case "NEED" -> context.put("content",db.queryForList("SELECT scene,remark,status,deleted FROM buddy_demand WHERE id=?",objectId));
            case "STATUS" -> context.put("content",db.queryForList("SELECT mood,text,expires_at AS expiresAt FROM user_status WHERE user_id=? AND expires_at>CURRENT_TIMESTAMP",objectId));
            default -> CompanionService.require(false,HttpStatus.BAD_REQUEST,"未知工单对象");
        }
        return Result.ok(context);
    }
    public record ActionInput(String type,long id,String action,String reason){}
    @PostMapping("/actions") @Transactional public Object action(@RequestBody ActionInput body,Principal p){
        CompanionService.require(body.type()!=null && body.action()!=null,HttpStatus.BAD_REQUEST,"请选择对象和处置动作");
        CompanionService.require(body.reason()!=null && !body.reason().isBlank() && body.reason().length()<=500,HttpStatus.BAD_REQUEST,"请填写处置原因（不超过500字）");
        int changed=0;
        if(Set.of("NEED","APPLICATION").contains(body.type())){
            CompanionService.require(Set.of("HIDE","RESTORE").contains(body.action()),HttpStatus.BAD_REQUEST,"请选择下架或恢复");
            String table=body.type().equals("NEED")?"buddy_demand":"match_application";
            int hidden=body.action().equals("HIDE")?1:0;
            changed=db.update("UPDATE "+table+" SET deleted=? WHERE id=? AND deleted<>?",hidden,body.id(),hidden);
            if(body.type().equals("NEED")) {
                // Invalidate only after commit so readers cannot refill the cache with pre-action rows.
                org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override public void afterCommit() {
                            Set<String> keys=redis.keys("square:*");
                            if(keys!=null && !keys.isEmpty()) redis.delete(keys);
                        }
                    });
            }
        }else if("STATUS".equals(body.type())){
            CompanionService.require("HIDE".equals(body.action()),HttpStatus.BAD_REQUEST,"状态仅支持移除");
            changed=db.update("DELETE FROM user_status WHERE user_id=?",body.id());
        }else if(Set.of("REPORT","DISPUTE").contains(body.type())){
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
