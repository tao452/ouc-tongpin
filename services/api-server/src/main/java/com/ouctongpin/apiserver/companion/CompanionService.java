package com.ouctongpin.apiserver.companion;

import com.ouctongpin.apiserver.auth.service.CampusVerification;
import com.ouctongpin.apiserver.moderation.ModerationClient;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.scheduling.annotation.Scheduled;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;

/** Local V1: persistent application -> conversation -> attendance -> review -> credit. */
@Service
public class CompanionService {
    private final JdbcTemplate db;
    private final ModerationClient moderation;
    private final Clock clock;
    public static final Map<String,List<String>> STATUS_WORDS = Map.of(
        "MOOD", List.of("开心", "想静静", "有点累", "摸鱼中", "放空"),
        "INTENT", List.of("想打球", "求饭搭", "找自习搭", "想看电影", "缺个搭子", "散步", "看海"));
    /** 搭子簿的活动分组：与再约页、广场/首页口径一致。 */
    public static final List<String> BUDDY_GROUPS = List.of("运动", "学习", "美食", "娱乐", "其他");
    public static final int BUDDY_NOTE_MAX = 100;
    public static final List<String> TOPICS = List.of("最近想参加什么活动？", "这周哪天有空？", "最喜欢校园里的哪个角落？",
        "你通常在哪个食堂吃饭？", "最近在看什么书？", "想一起尝试什么运动？", "你更喜欢清晨还是傍晚？",
        "下次一起去看海吗？", "有什么想推荐的电影？", "自习时喜欢安静还是讨论？", "今天有什么开心的小事？", "我们约在哪里见面？");

    @org.springframework.beans.factory.annotation.Autowired
    public CompanionService(JdbcTemplate db, ModerationClient moderation) {
        this(db, moderation, Clock.system(ZoneId.of("Asia/Shanghai")));
    }
    CompanionService(JdbcTemplate db, ModerationClient moderation, Clock clock) {
        this.db=db; this.moderation=moderation; this.clock=clock;
    }
    private Timestamp now() { return Timestamp.valueOf(LocalDateTime.now(clock)); }
    private static long number(Map<String,Object> row,String key) { return ((Number)row.get(key)).longValue(); }
    private static Map<String,Object> map(Object... pairs) {
        Map<String,Object> result=new LinkedHashMap<>();
        for(int i=0;i<pairs.length;i+=2) result.put((String)pairs[i],pairs[i+1]);
        return result;
    }
    public static void require(boolean condition, HttpStatus status, String message) {
        if(!condition) throw new org.springframework.web.server.ResponseStatusException(status,message);
    }
    private Map<String,Object> one(String sql,Object... args) {
        List<Map<String,Object>> rows=db.queryForList(sql,args);
        require(!rows.isEmpty(),HttpStatus.NOT_FOUND,"记录不存在或已失效");
        return rows.get(0);
    }
    private long insert(String sql,Object... args) {
        GeneratedKeyHolder keys=new GeneratedKeyHolder();
        db.update(connection->{var s=connection.prepareStatement(sql,Statement.RETURN_GENERATED_KEYS);
            for(int i=0;i<args.length;i++) s.setObject(i+1,args[i]); return s;},keys);
        return Objects.requireNonNull(keys.getKey()).longValue();
    }
    private void lockUser(long user) { one("SELECT id FROM users WHERE id=? AND deleted=0 FOR UPDATE",user); }
    private boolean isVerified(long user) {
        return db.queryForObject("SELECT COUNT(*) FROM auth WHERE user_id=? AND "
                + CampusVerification.SQL, Integer.class, user) > 0;
    }
    public void verified(long user) {
        require(isVerified(user), HttpStatus.FORBIDDEN, "请先完成校内身份认证");
    }
    public void moderate(String text,int max,boolean required) {
        require(text!=null && (!required || !text.isBlank()) && text.codePointCount(0,text.length())<=max,
            HttpStatus.BAD_REQUEST,"内容不能为空或超过长度限制");
        if(!text.isBlank()) moderation.requireAllowed(text);
    }
    public Map<String,Object> activeStatus(long user) {
        var rows=db.queryForList("SELECT group_name AS groupName,mood,text,expires_at AS expiresAt FROM user_status WHERE user_id=? AND expires_at>?",user,now());
        return rows.isEmpty()?null:rows.get(0);
    }
    public List<Map<String,Object>> statusFeed(long user) {
        return db.queryForList("SELECT s.user_id AS userId,u.nickname,s.mood,s.text,s.expires_at AS expiresAt "
            + "FROM user_status s JOIN users u ON u.id=s.user_id WHERE u.deleted=0 AND s.expires_at>? "
            + "AND s.user_id<>? ORDER BY s.created_at DESC LIMIT 20",now(),user);
    }
    @Transactional public Map<String,Object> setStatus(long user,String group,String mood,String text) {
        verified(user);
        require(group!=null && mood!=null,HttpStatus.BAD_REQUEST,"请选择状态词");
        require(STATUS_WORDS.getOrDefault(group,List.of()).contains(mood),HttpStatus.BAD_REQUEST,"请选择有效状态词");
        moderate(text,50,false); lockUser(user);
        db.update("DELETE FROM user_status WHERE user_id=?",user);
        db.update("INSERT INTO user_status(user_id,group_name,mood,text,expires_at,created_at) VALUES(?,?,?,?,?,?)",
            user,group,mood,text.trim(),Timestamp.valueOf(LocalDateTime.now(clock).plusHours(24)),now());
        return activeStatus(user);
    }
    @Transactional public void clearStatus(long user) { db.update("DELETE FROM user_status WHERE user_id=?",user); }
    /** DB expiry also handles service restarts/lost queue entries; reads enforce expiry immediately. */
    @Scheduled(fixedDelay=10000) public void burnExpired() { db.update("DELETE FROM user_status WHERE expires_at<=?",now()); }

    public Map<String,Object> profile(long user) {
        var row=one("SELECT id AS userId,nickname,avatar AS avatarUrl,bio FROM users WHERE id=? AND deleted=0",user);
        for(var entry:Map.of("INTEREST","interestTags","TABOO","tabooTags","WANT","wantTags").entrySet())
            row.put(entry.getValue(),db.queryForList("SELECT tag_name FROM user_tag WHERE user_id=? AND tag_type=? ORDER BY id",String.class,user,entry.getKey()));
        row.put("status",activeStatus(user));
        row.put("verified", isVerified(user));
        row.put("credit",credit(user)); return row;
    }
    public Map<String,Object> credit(long user) {
        var scores=db.queryForList("SELECT score FROM user_credit WHERE user_id=?",Integer.class,user);
        return map("score",scores.isEmpty()?80:scores.get(0),"attended",db.queryForObject("SELECT COUNT(*) FROM credit_event WHERE user_id=? AND kind='ATTENDANCE'",Integer.class,user),
            "reviewed",db.queryForObject("SELECT COUNT(*) FROM companion_review WHERE target_id=?",Integer.class,user));
    }
    public List<Map<String,Object>> creditHistory(long user) {
        return db.queryForList("SELECT id,kind,delta,score_after AS scoreAfter,created_at AS createdAt FROM credit_event WHERE user_id=? ORDER BY id DESC LIMIT 100",user);
    }
    /** Call inside a transaction. Sorted user locks are acquired by multi-user callers. */
    private void changeCredit(long user,String key,String kind,int delta) {
        lockUser(user);
        if(db.queryForObject("SELECT COUNT(*) FROM credit_event WHERE user_id=? AND event_key=?",Integer.class,user,key)>0) return;
        if(db.queryForObject("SELECT COUNT(*) FROM user_credit WHERE user_id=?",Integer.class,user)==0)
            db.update("INSERT INTO user_credit(user_id,score,updated_at) VALUES(?,80,?)",user,now());
        int previous=db.queryForObject("SELECT score FROM user_credit WHERE user_id=?",Integer.class,user);
        if(delta>0) {
            int earned=db.queryForObject("SELECT COALESCE(SUM(delta),0) FROM credit_event WHERE user_id=? AND delta>0 AND created_at>=?",Integer.class,
                user,Timestamp.valueOf(LocalDate.now(clock).atStartOfDay()));
            delta=Math.min(delta,Math.max(0,5-earned));
        }
        int next=Math.max(0,Math.min(100,previous+delta));
        db.update("INSERT INTO credit_event(user_id,event_key,kind,delta,score_after,created_at) VALUES(?,?,?,?,?,?)",user,key,kind,next-previous,next,now());
        db.update("UPDATE user_credit SET score=?,updated_at=? WHERE user_id=?",next,now(),user);
    }
    @Transactional public long ensureConversation(long a,long b) {
        require(a!=b,HttpStatus.BAD_REQUEST,"不能与自己创建对话");
        long low=Math.min(a,b),high=Math.max(a,b); lockUser(low);lockUser(high);
        var existing=db.queryForList("SELECT id FROM companion_conversation WHERE user_low=? AND user_high=?",Long.class,low,high);
        return existing.isEmpty()?insert("INSERT INTO companion_conversation(user_low,user_high,created_at) VALUES(?,?,?)",low,high,now()):existing.get(0);
    }
    /** 两人是否已是搭子（显式好友关系，独立于会话）；推荐池与重复申请去重请用 linkedUserIds。 */
    public boolean isBuddy(long a,long b){
        long low=Math.min(a,b),high=Math.max(a,b);
        return db.queryForObject("SELECT COUNT(*) FROM buddy_relation WHERE user_low=? AND user_high=?",Integer.class,low,high)>0;
    }
    /** 我已有的搭子 id 集合，供推荐池一次查完，避免逐人查询。 */
    public java.util.Set<Long> buddyIds(long user){
        var rows=db.queryForList("SELECT user_low,user_high FROM buddy_relation WHERE user_low=? OR user_high=?",user,user);
        java.util.Set<Long> ids=new java.util.HashSet<>();
        for(var row:rows){
            long low=number(row,"user_low"),high=number(row,"user_high");
            ids.add(low==user?high:low);
        }
        return ids;
    }
    /** 已建立联系的人（搭子 ∪ 最近对话）：推荐池排除，避免对已匹配的人重复推荐。 */
    public java.util.Set<Long> linkedUserIds(long user){
        java.util.Set<Long> ids=new java.util.HashSet<>(buddyIds(user));
        var rows=db.queryForList("SELECT user_low,user_high FROM companion_conversation WHERE user_low=? OR user_high=?",user,user);
        for(var row:rows){
            long low=number(row,"user_low"),high=number(row,"user_high");
            ids.add(low==user?high:low);
        }
        return ids;
    }

    /** 我的搭子簿（档案视角）：与最近对话完全解耦；备注/分组按双方各自保存，仅自己可见。 */
    public List<Map<String,Object>> buddies(long user){
        var rows=db.queryForList("SELECT * FROM buddy_relation WHERE user_low=? OR user_high=? ORDER BY id DESC LIMIT 100",user,user);
        List<Map<String,Object>> result=new ArrayList<>();
        for(var row:rows){
            boolean amLow=number(row,"user_low")==user;
            long target=amLow?number(row,"user_high"):number(row,"user_low");
            Map<String,Object> item=new LinkedHashMap<>();
            var live=db.queryForList("SELECT id,nickname,avatar AS avatarUrl,bio FROM users WHERE id=? AND deleted=0",target);
            if(live.isEmpty()){
                // 对方已注销：不抛 404 拖垮整个列表，只返回占位卡片与本人私有备注。
                item.put("userId",target);
                item.put("nickname","已注销同学");
                item.put("unavailable",true);
            }else{
                item.putAll(profile(target));
                item.put("unavailable",false);
            }
            item.put("id",number(row,"id"));
            item.put("addedAt",row.get("addedAt"));
            item.put("note",amLow?row.get("note_low"):row.get("note_high"));
            item.put("groupName",amLow?row.get("group_low"):row.get("group_high"));
            item.put("conversationId",conversationIdOf(user,target));
            result.add(item);
        }
        return result;
    }

    private Long conversationIdOf(long user,long target){
        long low=Math.min(user,target),high=Math.max(user,target);
        var rows=db.queryForList("SELECT id FROM companion_conversation WHERE user_low=? AND user_high=?",
                Long.class,low,high);
        return rows.isEmpty()?null:rows.get(0);
    }

    /** 初始分组取两人最近一次通过的招募活动类型；无记录则归入「其他」，用户可自行调整。 */
    private String inferBuddyGroup(long a,long b){
        var rows=db.queryForList("SELECT d.scene FROM match_application a JOIN buddy_demand d ON d.id=a.demand_id "
            + "WHERE a.deleted=0 AND a.status='ACCEPTED' AND a.demand_id>0 "
            + "AND ((a.applicant_user_id=? AND a.target_user_id=?) OR (a.applicant_user_id=? AND a.target_user_id=?)) "
            + "ORDER BY a.id DESC LIMIT 1",a,b,b,a);
        if(!rows.isEmpty()){
            String scene=String.valueOf(rows.get(0).get("scene"));
            if(BUDDY_GROUPS.contains(scene)) return scene;
        }
        return "其他";
    }

    /** 从已有会话添加搭子：校验会话归属后幂等写入好友关系，不改变聊天记录。 */
    @Transactional public Map<String,Object> addBuddy(long user,long conversationId){
        var conversation=member(user,conversationId,false);
        long target=other(conversation,user);
        long low=Math.min(user,target),high=Math.max(user,target);
        String group=inferBuddyGroup(low,high);
        if(db.queryForObject("SELECT COUNT(*) FROM buddy_relation WHERE user_low=? AND user_high=?",
                Integer.class,low,high)==0){
            try {
                insert("INSERT INTO buddy_relation(user_low,user_high,created_at,note_low,group_low,note_high,group_high) "
                    + "VALUES(?,?,?,'',?,'',?)",low,high,now(),group,group);
            } catch(org.springframework.dao.DuplicateKeyException ignored){ /* 并发重复添加，按幂等处理 */ }
        }
        Map<String,Object> item=new LinkedHashMap<>();
        var live=db.queryForList("SELECT id,nickname,avatar AS avatarUrl,bio FROM users WHERE id=? AND deleted=0",target);
        if(live.isEmpty()){
            item.put("userId",target);item.put("nickname","已注销同学");item.put("unavailable",true);
        }else{
            item.putAll(profile(target));item.put("unavailable",false);
        }
        var relation=one("SELECT note_low,group_low,note_high,group_high FROM buddy_relation WHERE user_low=? AND user_high=?",low,high);
        boolean amLow=low==user;
        item.put("note",amLow?relation.get("note_low"):relation.get("note_high"));
        item.put("groupName",amLow?relation.get("group_low"):relation.get("group_high"));
        item.put("addedAt",now());
        item.put("conversationId",conversationId);
        return item;
    }

    /** 更新我在搭子簿里的私有备注与活动分组：只写自己一侧，永不进入公开画像或匹配算法。 */
    @Transactional public Map<String,Object> updateBuddyNote(long user,long targetUserId,String note,String groupName){
        require(user!=targetUserId,HttpStatus.BAD_REQUEST,"不能给自己写备注");
        require(note!=null && note.codePointCount(0,note.length())<=BUDDY_NOTE_MAX,
            HttpStatus.BAD_REQUEST,"备注不能超过100字");
        require(BUDDY_GROUPS.contains(groupName),HttpStatus.BAD_REQUEST,"请选择有效的活动分组");
        long low=Math.min(user,targetUserId),high=Math.max(user,targetUserId);
        String trimmed=note.trim();
        int changed=user==low
            ? db.update("UPDATE buddy_relation SET note_low=?,group_low=? WHERE user_low=? AND user_high=?",trimmed,groupName,low,high)
            : db.update("UPDATE buddy_relation SET note_high=?,group_high=? WHERE user_low=? AND user_high=?",trimmed,groupName,low,high);
        require(changed==1,HttpStatus.NOT_FOUND,"搭子关系不存在，请先添加为搭子");
        return map("userId",targetUserId,"note",trimmed,"groupName",groupName);
    }

    /** 删除搭子只解除好友关系；会话、消息、到场与互评记录全部保留，便于取证与再匹配。 */
    @Transactional public void removeBuddy(long user,long targetUserId){
        require(user!=targetUserId,HttpStatus.BAD_REQUEST,"不能删除自己");
        long low=Math.min(user,targetUserId),high=Math.max(user,targetUserId);
        db.update("DELETE FROM buddy_relation WHERE user_low=? AND user_high=?",low,high);
    }
    private Map<String,Object> member(long user,long id,boolean lock) {
        var row=one("SELECT * FROM companion_conversation WHERE id=?"+(lock?" FOR UPDATE":""),id);
        require(number(row,"user_low")==user || number(row,"user_high")==user,HttpStatus.FORBIDDEN,"这不是你的对话"); return row;
    }
    private long other(Map<String,Object> conversation,long user) {
        return number(conversation,"user_low")==user?number(conversation,"user_high"):number(conversation,"user_low");
    }
    public List<Map<String,Object>> conversations(long user) {
        var rows=db.queryForList("SELECT id,user_low,user_high,created_at AS createdAt FROM companion_conversation WHERE user_low=? OR user_high=? ORDER BY id DESC LIMIT 100",user,user);
        for(var row:rows){long target=other(row,user); row.put("counterpart",profile(target));
            var last=db.queryForList("SELECT content FROM companion_message WHERE conversation_id=? ORDER BY id DESC LIMIT 1",String.class,number(row,"id"));
            row.put("lastMessage",last.isEmpty()?"匹配成功，打个招呼吧":last.get(0));row.remove("user_low");row.remove("user_high");}
        return rows;
    }
    public Map<String,Object> conversation(long user,long id) {
        var row=member(user,id,false); long target=other(row,user);
        return map("id",id,"counterpart",profile(target),"topics",TOPICS,
            "myAttendance",db.queryForObject("SELECT COUNT(*) FROM companion_attendance WHERE conversation_id=? AND user_id=?",Integer.class,id,user)>0,
            "otherAttendance",db.queryForObject("SELECT COUNT(*) FROM companion_attendance WHERE conversation_id=? AND user_id=?",Integer.class,id,target)>0,
            "reviewed",db.queryForObject("SELECT COUNT(*) FROM companion_review WHERE reviewer_id=? AND target_id=?",Integer.class,user,target)>0);
    }
    public List<Map<String,Object>> messages(long user,long id,long after) {
        member(user,id,false);
        var rows=after>0?db.queryForList("SELECT id,sender_id AS senderId,content,created_at AS createdAt FROM companion_message WHERE conversation_id=? AND id>? ORDER BY id LIMIT 100",id,after):
            db.queryForList("SELECT id,sender_id AS senderId,content,created_at AS createdAt FROM companion_message WHERE conversation_id=? ORDER BY id DESC LIMIT 100",id);
        if(after<=0) Collections.reverse(rows);
        for(var row:rows){row.put("mine",number(row,"senderId")==user);row.remove("senderId");} return rows;
    }
    @Transactional public long send(long user,long id,String clientId,String text) {
        member(user,id,true);verified(user);
        require(clientId!=null && clientId.matches("[A-Za-z0-9_-]{8,64}"),HttpStatus.BAD_REQUEST,"消息请求标识无效");
        var old=db.queryForList("SELECT id,content FROM companion_message WHERE conversation_id=? AND sender_id=? AND client_id=?",id,user,clientId);
        if(!old.isEmpty()){require(Objects.equals(old.get(0).get("content"),text),HttpStatus.CONFLICT,"重复标识的消息内容不同");return number(old.get(0),"id");}
        moderate(text,500,true);
        return insert("INSERT INTO companion_message(conversation_id,sender_id,client_id,content,created_at) VALUES(?,?,?,?,?)",id,user,clientId,text,now());
    }
    @Transactional public Map<String,Object> attend(long user,long id) {
        var row=member(user,id,true);verified(user);
        if(db.queryForObject("SELECT COUNT(*) FROM companion_attendance WHERE conversation_id=? AND user_id=?",Integer.class,id,user)==0)
            db.update("INSERT INTO companion_attendance(conversation_id,user_id,confirmed_at) VALUES(?,?,?)",id,user,now());
        if(db.queryForObject("SELECT COUNT(*) FROM companion_attendance WHERE conversation_id=?",Integer.class,id)==2) {
            for(long participant:List.of(number(row,"user_low"),number(row,"user_high")))
                changeCredit(participant,"attendance:"+id,"ATTENDANCE",2);
        }
        return conversation(user,id);
    }
    @Transactional public Map<String,Object> review(long user,long id,int rating,String text) {
        var row=member(user,id,true);verified(user);long target=other(row,user);
        require(rating>=1 && rating<=5,HttpStatus.BAD_REQUEST,"评分必须为1到5的整数");
        require(db.queryForObject("SELECT COUNT(*) FROM companion_attendance WHERE conversation_id=?",Integer.class,id)==2,HttpStatus.CONFLICT,"双方确认到场后才能互评");
        require(db.queryForObject("SELECT COUNT(*) FROM companion_review WHERE reviewer_id=? AND target_id=?",Integer.class,user,target)==0,HttpStatus.CONFLICT,"你已评价过这位搭子，每个方向只能评价一次");
        moderate(text,200,false);
        long reviewId=insert("INSERT INTO companion_review(conversation_id,reviewer_id,target_id,rating,content,created_at) VALUES(?,?,?,?,?,?)",id,user,target,rating,text.trim(),now());
        changeCredit(target,"review:"+reviewId,"REVIEW",rating>=4?1:rating<=2?-1:0);
        return credit(target);
    }
    @Transactional public long ticket(long user,String type,String objectType,long objectId,String reason) {
        verified(user);moderate(reason,500,true);
        require(type!=null && objectType!=null,HttpStatus.BAD_REQUEST,"请选择工单类型和对象");
        require(Set.of("REPORT","DISPUTE").contains(type),HttpStatus.BAD_REQUEST,"工单类型无效");
        if("DISPUTE".equals(type)) {require("CONVERSATION".equals(objectType),HttpStatus.BAD_REQUEST,"履约纠纷须关联对话");member(user,objectId,false);}
        else switch(objectType){
            case "NEED" -> one("SELECT id FROM buddy_demand WHERE id=? AND deleted=0",objectId);
            case "STATUS" -> require(activeStatus(objectId)!=null,HttpStatus.NOT_FOUND,"状态已失效");
            case "CONVERSATION" -> member(user,objectId,false);
            default -> throw new org.springframework.web.server.ResponseStatusException(HttpStatus.BAD_REQUEST,"举报对象无效");
        }
        lockUser(user);
        require(db.queryForObject("SELECT COUNT(*) FROM companion_ticket WHERE reporter_id=? AND type=? AND object_type=? AND object_id=?",Integer.class,user,type,objectType,objectId)==0,HttpStatus.CONFLICT,"该对象已提交过工单");
        return insert("INSERT INTO companion_ticket(reporter_id,type,object_type,object_id,reason,status,created_at) VALUES(?,?,?,?,?,'OPEN',?)",user,type,objectType,objectId,reason.trim(),now());
    }

    @Transactional public void rejectApplication(long user,long id) {
        int changed=db.update("UPDATE match_application SET status='REJECTED',updated_at=? WHERE id=? AND target_user_id=? AND status='PENDING' AND deleted=0",now(),id,user);
        require(changed==1,HttpStatus.CONFLICT,"申请已处理或不属于你");
    }
    @Transactional public void noShow(long ticketId,String reason) {
        var ticket=one("SELECT * FROM companion_ticket WHERE id=? AND type='DISPUTE' FOR UPDATE",ticketId);
        require("OPEN".equals(ticket.get("status")),HttpStatus.CONFLICT,"纠纷已处理");
        long reporter=number(ticket,"reporter_id");
        var conversation=member(reporter,number(ticket,"object_id"),true);
        long target=other(conversation,reporter);
        // A disputed pair can only cause one no-show deduction, even if multiple reports exist.
        changeCredit(target,"no-show:"+number(ticket,"object_id"),"NO_SHOW",-5);
        db.update("UPDATE companion_ticket SET status='RESOLVED',resolution=?,resolved_at=? WHERE id=?",reason,now(),ticketId);
    }
}
