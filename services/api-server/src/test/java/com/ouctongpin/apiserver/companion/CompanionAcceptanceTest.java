package com.ouctongpin.apiserver.companion;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.ouctongpin.apiserver.auth.config.*;
import com.ouctongpin.apiserver.common.GlobalExceptionHandler;
import com.ouctongpin.apiserver.match.controller.MatchApplicationController;
import com.ouctongpin.apiserver.match.service.MatchApplicationService;
import com.ouctongpin.apiserver.moderation.ModerationClient;
import org.junit.jupiter.api.*;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest(classes=CompanionAcceptanceTest.TestApplication.class,properties={
 "spring.datasource.url=jdbc:h2:mem:companion;MODE=MySQL;DATABASE_TO_UPPER=false;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000",
 "spring.datasource.driver-class-name=org.h2.Driver","spring.datasource.username=sa","spring.datasource.password=",
 "spring.sql.init.mode=never","jwt.secret=companion-test-only-key-not-production-1234567890",
 "admin.allowed-user-ids=20","spring.main.banner-mode=off"})
@AutoConfigureMockMvc
class CompanionAcceptanceTest {
 @Configuration @EnableAutoConfiguration @MapperScan("com.ouctongpin.apiserver.**.mapper")
 @Import({SecurityConfig.class,JwtUtil.class,CompanionService.class,CompanionController.class,
   OperationsController.class,MatchApplicationService.class,MatchApplicationController.class,GlobalExceptionHandler.class})
 static class TestApplication {}
 @Autowired MockMvc mvc;
 @Autowired JdbcTemplate db;
 @Autowired ObjectMapper json;
 @Autowired JwtUtil jwt;
 @Autowired CompanionService service;
 @MockBean ModerationClient moderation;
 @MockBean StringRedisTemplate redis;
 @BeforeEach void setup(){
  db.execute("DROP ALL OBJECTS");
  new ResourceDatabasePopulator(new ClassPathResource("auth-security-schema.sql"),new ClassPathResource("companion-schema.sql")).execute(Objects.requireNonNull(db.getDataSource()));
  for(int id=1;id<=20;id++){
   db.update("INSERT INTO users(id,nickname,deleted) VALUES(?,?,0)",id,"合成同学"+id);
   if(id!=4) db.update("INSERT INTO auth(user_id,student_no) VALUES(?,?)",id,"SYNTHETIC-"+id);
  }
 }
 MvcResult postAs(long user,String path,String body)throws Exception{
  var req=post(path).contentType(MediaType.APPLICATION_JSON).content(body);
  if(user>0)req.header("Authorization","Bearer "+jwt.generateToken(user));
  return mvc.perform(req).andReturn();
 }
 int postCode(long user,String path,String body)throws Exception{return postAs(user,path,body).getResponse().getStatus();}
 int putCode(long user,String path,String body)throws Exception{
  var req=put(path).contentType(MediaType.APPLICATION_JSON).content(body);
  if(user>0)req.header("Authorization","Bearer "+jwt.generateToken(user));
  return mvc.perform(req).andReturn().getResponse().getStatus();
 }
 int count(String table){return db.queryForObject("SELECT COUNT(*) FROM "+table,Integer.class);}
 int score(long user){return ((Number)service.credit(user).get("score")).intValue();}
 long pair(){return service.ensureConversation(1,2);}
 long ready(){long id=pair();service.attend(1,id);service.attend(2,id);return id;}
 String review(long id){return "/api/companion/conversations/"+id+"/reviews";}
 String message(long id){return "/api/companion/conversations/"+id+"/messages";}

 @Test void casOnlyAccountCanUseVerifiedCompanionActions()throws Exception{
  db.update("UPDATE auth SET verified=1,student_no=NULL WHERE user_id=1");
  assertEquals(true,service.profile(1).get("verified"));
  service.setStatus(1,"INTENT","找自习搭","图书馆自习");
  long id=ready();
  assertEquals(200,postCode(1,message(id),"{\"clientId\":\"cas-message\",\"text\":\"你好\"}"));
  assertEquals(200,postCode(1,review(id),"{\"rating\":5,\"text\":\"\"}"));
 }

 @Test void acceptedApplicationCreatesOneConversation()throws Exception{
  assertEquals(200,postCode(1,"/api/match/applications","{\"source\":\"PROFILE\",\"targetUserId\":2}"));
  assertEquals(200,postCode(2,"/api/match/applications/1/accept","{}"));
  assertEquals(409,postCode(2,"/api/match/applications/1/accept","{}"));
  assertEquals(1,count("companion_conversation"));
 }
 @Test void concurrentAcceptCannotCreateDuplicateConversation()throws Exception{
  postAs(1,"/api/match/applications","{\"source\":\"PROFILE\",\"targetUserId\":2}");
  var codes=concurrent(()->postCode(2,"/api/match/applications/1/accept","{}"));
  assertEquals(1,codes.stream().filter(c->c==200).count());assertEquals(9,codes.stream().filter(c->c==409).count());assertEquals(1,count("companion_conversation"));
 }
 @Test void rejectedApplicationCannotBeAccepted()throws Exception{
  postAs(1,"/api/match/applications","{\"source\":\"PROFILE\",\"targetUserId\":2}");
  assertEquals(409,postCode(3,"/api/companion/applications/1/reject","{}"));
  assertEquals(200,postCode(2,"/api/companion/applications/1/reject","{}"));
  assertEquals(409,postCode(2,"/api/match/applications/1/accept","{}"));assertEquals(0,count("companion_conversation"));
 }
 @Test void messageRetryIsIdempotentButConflictingPayloadIsRejected()throws Exception{
  long id=pair();String first="{\"clientId\":\"synthetic_001\",\"text\":\"你好\"}";
  assertEquals(200,postCode(1,message(id),first));assertEquals(200,postCode(1,message(id),first));
  assertEquals(409,postCode(1,message(id),first.replace("你好","改内容")));assertEquals(1,count("companion_message"));
 }
 @Test void outsiderCannotReadOrWriteConversation()throws Exception{
  long id=pair();assertEquals(403,postCode(3,message(id),"{\"clientId\":\"synthetic_002\",\"text\":\"越权\"}"));
  assertEquals(403,mvc.perform(get(message(id)).header("Authorization","Bearer "+jwt.generateToken(3L))).andReturn().getResponse().getStatus());assertEquals(0,count("companion_message"));
 }
 @Test void reviewRequiresBothAttendance()throws Exception{
  long id=pair();assertEquals(409,postCode(1,review(id),"{\"rating\":5,\"text\":\"\"}"));service.attend(1,id);
  assertEquals(409,postCode(1,review(id),"{\"rating\":5,\"text\":\"\"}"));assertEquals(80,score(1));assertEquals(0,count("companion_review"));
 }
 @Test void attendanceRetryDoesNotMultiplyCredit(){long id=ready();for(int i=0;i<3;i++){service.attend(1,id);service.attend(2,id);}assertEquals(82,score(1));assertEquals(82,score(2));assertEquals(2,count("credit_event"));}
 @Test void reviewRetryNewBodyNewSessionStillOnlyOnePerDirection()throws Exception{
  long id=ready();assertEquals(200,postCode(1,review(id),"{\"rating\":5,\"text\":\"准时\"}"));
  for(int i=0;i<3;i++)assertEquals(409,postCode(1,review(id),"{\"rating\":4,\"text\":\"修改后重试\",\"requestId\":\"new"+i+"\"}"));
  assertEquals(83,score(2));assertEquals(1,count("companion_review"));assertEquals(3,count("credit_event"));
 }
 @Test void tenParallelReviewsProduceOneEvent()throws Exception{
  long id=ready();var codes=concurrent(()->postCode(1,review(id),"{\"rating\":5,\"text\":\"准时\"}"));
  assertEquals(1,codes.stream().filter(c->c==200).count());assertEquals(9,codes.stream().filter(c->c==409).count());assertEquals(83,score(2));assertEquals(1,count("companion_review"));
 }
 @Test void reverseDirectionIsIndependent(){long id=ready();service.review(1,id,5,"");service.review(2,id,1,"");assertEquals(81,score(1));assertEquals(83,score(2));assertEquals(2,count("companion_review"));}
 @Test void samePairReusesConversationAndCannotReearn(){long id=ready();service.review(1,id,5,"");assertEquals(id,service.ensureConversation(2,1));assertThrows(ResponseStatusException.class,()->service.review(1,id,5,""));assertEquals(83,score(2));}
 @Test void minimumRatingSubtractsOne(){long id=ready();service.review(1,id,1,"");assertEquals(81,score(2));}
 @Test void neutralRatingCreatesZeroDeltaEvent(){long id=ready();service.review(1,id,3,"");assertEquals(82,score(2));assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM credit_event WHERE kind='REVIEW' AND delta=0",Integer.class));}
 @Test void invalidRatingTypesAndBoundsHaveNoSideEffects()throws Exception{
  long id=ready();for(String value:List.of("0","6","-1","1.5","\"5\"","null","true","[]","{}","999999999999999999999999"))
   assertEquals(400,postCode(1,review(id),"{\"rating\":"+value+",\"text\":\"\"}"),value);
  assertEquals(400,postCode(1,review(id),"{\"text\":\"\"}"));assertEquals(0,count("companion_review"));assertEquals(82,score(2));
 }
 @Test void upperBoundaryIsClampedAndEventRemains(){long id=ready();db.update("UPDATE user_credit SET score=100 WHERE user_id=2");service.review(1,id,5,"");assertEquals(100,score(2));assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM credit_event WHERE kind='REVIEW' AND delta=0",Integer.class));}
 @Test void lowerBoundaryIsClamped(){long id=ready();db.update("UPDATE user_credit SET score=0 WHERE user_id=2");service.review(1,id,1,"");assertEquals(0,score(2));}
 @Test void exactUpperAndLowerEdges(){long id=ready();db.update("UPDATE user_credit SET score=99 WHERE user_id=2");db.update("UPDATE user_credit SET score=1 WHERE user_id=1");service.review(1,id,5,"");service.review(2,id,1,"");assertEquals(100,score(2));assertEquals(0,score(1));}
 @Test void dailyPositiveCreditLimitIsFive(){for(int target=2;target<=7;target++){if(target==4)continue;long id=service.ensureConversation(1,target);service.attend(1,id);service.attend(target,id);service.review(target,id,5,"");}assertEquals(85,score(1));}
 @Test void concurrentDifferentEventsDoNotLoseUpdates()throws Exception{
  long a=service.ensureConversation(1,2),b=service.ensureConversation(1,3);service.attend(1,a);service.attend(2,a);service.attend(1,b);service.attend(3,b);
  var pool=Executors.newFixedThreadPool(2);try{var first=pool.submit(()->service.review(2,a,1,""));var second=pool.submit(()->service.review(3,b,1,""));first.get(10,TimeUnit.SECONDS);second.get(10,TimeUnit.SECONDS);}finally{pool.shutdownNow();}assertEquals(82,score(1));
 }
 @Test void creditFailureRollsBackReviewThenRetrySucceeds()throws Exception{
  long id=ready();db.execute("ALTER TABLE credit_event ADD CONSTRAINT fail_review CHECK(kind <> 'REVIEW')");
  assertEquals(500,postCode(1,review(id),"{\"rating\":5,\"text\":\"\"}"));assertEquals(0,count("companion_review"));assertEquals(82,score(2));
  db.execute("ALTER TABLE credit_event DROP CONSTRAINT fail_review");assertEquals(200,postCode(1,review(id),"{\"rating\":5,\"text\":\"\"}"));assertEquals(83,score(2));
 }
 @Test void identityAndDeltaCannotBeForged()throws Exception{long id=ready();assertEquals(200,postCode(1,review(id),"{\"rating\":5,\"text\":\"\",\"reviewerId\":3,\"creditDelta\":99999}"));assertEquals(1,db.queryForObject("SELECT reviewer_id FROM companion_review",Integer.class));assertEquals(83,score(2));assertEquals(80,score(3));}
 @Test void authenticationRequired()throws Exception{long id=ready();assertEquals(401,postCode(0,review(id),"{\"rating\":5,\"text\":\"\"}"));assertEquals(0,count("companion_review"));}
 @Test void unverifiedParticipantCannotAttendOrReview()throws Exception{long id=service.ensureConversation(1,4);assertEquals(403,postCode(4,"/api/companion/conversations/"+id+"/attendance","{}"));assertEquals(403,postCode(4,review(id),"{\"rating\":5,\"text\":\"\"}"));}
 @Test void harmfulOrUnavailableContentHasNoWrites()throws Exception{
  long id=ready();when(moderation.requireAllowed(anyString())).thenThrow(new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY));
  assertEquals(422,postCode(1,review(id),"{\"rating\":5,\"text\":\"synthetic blocked\"}"));assertEquals(0,count("companion_review"));
  doThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE)).when(moderation).requireAllowed(anyString());
  assertEquals(503,postCode(1,message(id),"{\"clientId\":\"failure_001\",\"text\":\"synthetic text\"}"));assertEquals(0,count("companion_message"));
 }
 @Test void statusExpiresAndIsPhysicallyRemoved(){service.setStatus(1,"INTENT","想打球","一起运动");assertNotNull(service.activeStatus(1));db.update("UPDATE user_status SET expires_at=TIMESTAMP '2000-01-01 00:00:00' WHERE user_id=1");assertNull(service.activeStatus(1));service.burnExpired();assertEquals(0,count("user_status"));}
 @Test void statusFeedExcludesSelfExpiredAndDeletedUsers(){
  for(int id=1;id<=3;id++)service.setStatus(id,"MOOD","开心","合成状态");
  assertEquals(2,service.statusFeed(1).size());
  db.update("UPDATE user_status SET expires_at=TIMESTAMP '2000-01-01 00:00:00' WHERE user_id=2");
  db.update("UPDATE users SET deleted=1 WHERE id=3");
  assertTrue(service.statusFeed(1).isEmpty());
 }
 @Test void updatingStatusSurvivesOldExpiry(){service.setStatus(1,"MOOD","开心","");db.update("UPDATE user_status SET expires_at=TIMESTAMP '2000-01-01 00:00:00' WHERE user_id=1");service.setStatus(1,"INTENT","求饭搭","一起吃饭");service.burnExpired();assertEquals("求饭搭",service.activeStatus(1).get("mood"));}
 @Test void expiredStatusCannotBeUsedForApplication()throws Exception{assertEquals(410,postCode(1,"/api/match/applications","{\"source\":\"STATUS\",\"targetUserId\":2}"));assertEquals(0,count("match_application"));}
 @Test void anonymousResponsesDoNotExposeReviewer(){long id=ready();service.review(1,id,5,"私人评价");String response=service.creditHistory(2).toString();assertFalse(response.contains("reviewer"));assertFalse(response.contains("私人评价"));assertFalse(service.profile(2).containsKey("student_no"));}
 @Test void ordinaryUserCannotOperateAdmin()throws Exception{assertEquals(403,mvc.perform(get("/api/admin/companion/summary").header("Authorization","Bearer "+jwt.generateToken(1L))).andReturn().getResponse().getStatus());}
 @Test void disputeDispositionAndDeductionAreIdempotent()throws Exception{
  long id=pair();long ticket=service.ticket(1,"DISPUTE","CONVERSATION",id,"对方未到场，申请核查");String body="{\"type\":\"DISPUTE\",\"id\":"+ticket+",\"action\":\"NO_SHOW\",\"reason\":\"合成核查证据\"}";
  assertEquals(200,postCode(20,"/api/admin/companion/actions",body));assertEquals(75,score(2));assertEquals(409,postCode(20,"/api/admin/companion/actions",body));assertEquals(75,score(2));assertEquals(1,count("companion_audit"));
 }
 @Test void adminSurfaceOnlyExposesDispositionBacklog()throws Exception{
  String admin="Bearer "+jwt.generateToken(20L);
  var response=mvc.perform(get("/api/admin/companion/summary").header("Authorization",admin)).andReturn().getResponse();
  assertEquals(200,response.getStatus());JsonNode s=json.readTree(response.getContentAsByteArray()).get("data");
  Set<String> keys=new HashSet<>();s.fieldNames().forEachRemaining(keys::add);
  assertEquals(Set.of("reports","disputes","crisis","closed7d"),keys);
  assertEquals(400,mvc.perform(get("/api/admin/companion/items?type=NEED").header("Authorization",admin)).andReturn().getResponse().getStatus());
  assertEquals(400,mvc.perform(get("/api/admin/companion/items?type=CREDIT").header("Authorization",admin)).andReturn().getResponse().getStatus());
  assertEquals(200,mvc.perform(get("/api/admin/companion/items?type=AUDIT").header("Authorization",admin)).andReturn().getResponse().getStatus());
  assertEquals(400,postCode(20,"/api/admin/companion/actions","{\"type\":\"NEED\",\"id\":1,\"action\":\"HIDE\",\"reason\":\"不应允许二次人工下架\"}"));
 }
 @Test void duplicateReportsCannotFloodQueue(){long id=pair();service.ticket(1,"REPORT","CONVERSATION",id,"合成举报");assertThrows(ResponseStatusException.class,()->service.ticket(1,"REPORT","CONVERSATION",id,"重复举报"));assertEquals(1,count("companion_ticket"));}
 @Test void onlyAdminCanReadReportedConversationContext()throws Exception{
  long id=pair();service.send(1,id,"context-001","合成核查消息");service.attend(1,id);
  long ticket=service.ticket(1,"DISPUTE","CONVERSATION",id,"请求核查");
  String path="/api/admin/companion/tickets/"+ticket;
  assertEquals(403,mvc.perform(get(path).header("Authorization","Bearer "+jwt.generateToken(3L))).andReturn().getResponse().getStatus());
  var response=mvc.perform(get(path).header("Authorization","Bearer "+jwt.generateToken(20L))).andReturn().getResponse();
  assertEquals(200,response.getStatus());JsonNode data=json.readTree(response.getContentAsByteArray()).get("data");
  assertEquals(2,data.get("participants").size());assertEquals(1,data.get("attendance").size());
  assertFalse(data.has("messages"));
  assertFalse(response.getContentAsString().contains("合成核查消息"));
  assertFalse(response.getContentAsString().contains("student_no"));
 }
 @Test void nullStatusFieldsAreClientError()throws Exception{assertEquals(400,mvc.perform(put("/api/companion/status").header("Authorization","Bearer "+jwt.generateToken(1L)).contentType(MediaType.APPLICATION_JSON).content("{}")).andReturn().getResponse().getStatus());}
 @Test void outsiderCannotReviewOrConfirmAttendance()throws Exception{
  long id=ready();
  assertEquals(403,postCode(3,review(id),"{\"rating\":5,\"text\":\"\"}"));
  assertEquals(403,postCode(3,"/api/companion/conversations/"+id+"/attendance","{}"));
  assertEquals(0,count("companion_review"));assertEquals(2,count("companion_attendance"));
  assertEquals(2,count("credit_event"));assertEquals(82,score(2));
 }
 @Test void deletedAccountCannotUseAnExistingToken()throws Exception{
  long id=ready();String token=jwt.generateToken(1L);
  db.update("UPDATE users SET deleted=1 WHERE id=1");
  assertEquals(401,mvc.perform(post(review(id)).header("Authorization","Bearer "+token)
      .contentType(MediaType.APPLICATION_JSON).content("{\"rating\":5,\"text\":\"\"}"))
      .andReturn().getResponse().getStatus());
  assertEquals(0,count("companion_review"));assertEquals(82,score(2));
 }
 @org.junit.jupiter.params.ParameterizedTest
 @org.junit.jupiter.params.provider.ValueSource(ints={422,503})
 void everyCompanionTextEntryFailsClosed(int status)throws Exception{
  long id=ready();service.setStatus(1,"MOOD","开心","原有状态");
  when(moderation.requireAllowed(anyString())).thenThrow(new ResponseStatusException(HttpStatus.valueOf(status)));
  assertEquals(status,postCode(1,review(id),"{\"rating\":5,\"text\":\"待审核内容\"}"));
  assertEquals(status,postCode(1,message(id),"{\"clientId\":\"blocked-message\",\"text\":\"待审核内容\"}"));
  assertEquals(status,postCode(1,"/api/match/applications","{\"source\":\"PROFILE\",\"targetUserId\":3,\"context\":\"待审核内容\"}"));
  assertEquals(status,postCode(1,"/api/companion/tickets","{\"type\":\"REPORT\",\"objectType\":\"CONVERSATION\",\"objectId\":"+id+",\"reason\":\"待审核内容\"}"));
  assertEquals(status,mvc.perform(put("/api/companion/status").header("Authorization","Bearer "+jwt.generateToken(1L))
      .contentType(MediaType.APPLICATION_JSON).content("{\"group\":\"MOOD\",\"mood\":\"开心\",\"text\":\"待审核内容\"}"))
      .andReturn().getResponse().getStatus());
  for(String table:List.of("companion_review","companion_message","match_application","companion_ticket"))assertEquals(0,count(table),table);
  assertEquals("原有状态",service.activeStatus(1).get("text"));assertEquals(82,score(2));assertEquals(2,count("credit_event"));
 }
 @Test void reviewTextBoundaryCannotBypassCreditRules()throws Exception{
  long id=ready();
  assertEquals(400,postCode(1,review(id),json.writeValueAsString(Map.of("rating",5,"text","好".repeat(201)))));
  assertEquals(0,count("companion_review"));assertEquals(82,score(2));
  assertEquals(200,postCode(1,review(id),json.writeValueAsString(Map.of("rating",5,"text","好".repeat(200)))));
  assertEquals(83,score(2));assertEquals(1,count("companion_review"));
 }
 @Test void exactExpiryBoundaryAndReplacementUseTwentyFourHours(){
  var zone=java.time.ZoneId.of("Asia/Shanghai");
  var start=java.time.Instant.parse("2026-12-04T15:59:59Z");
  var before=new CompanionService(db,moderation,java.time.Clock.fixed(start,zone));
  before.setStatus(1,"MOOD","开心","合成状态");
  var deadline=db.queryForObject("SELECT expires_at FROM user_status WHERE user_id=1",java.sql.Timestamp.class).toLocalDateTime();
  assertEquals(java.time.LocalDateTime.of(2026,12,5,23,59,59),deadline);
  var near=new CompanionService(db,moderation,java.time.Clock.fixed(start.plusSeconds(86399),zone));
  assertNotNull(near.activeStatus(1));
  var at=new CompanionService(db,moderation,java.time.Clock.fixed(start.plusSeconds(86400),zone));
  assertNull(at.activeStatus(1));assertTrue(at.statusFeed(2).isEmpty());
  at.setStatus(1,"INTENT","想打球","更新状态");at.burnExpired();
  assertEquals("更新状态",at.activeStatus(1).get("text"));
  var later=new CompanionService(db,moderation,java.time.Clock.fixed(start.plusSeconds(172800),zone));
  later.burnExpired();assertEquals(0,count("user_status"));
 }
 @Test void dailyCapResetsAtShanghaiMidnightButOldPairsCannotReearn(){
  var zone=java.time.ZoneId.of("Asia/Shanghai");
  var clock=java.time.Clock.fixed(java.time.Instant.parse("2026-12-04T15:59:59Z"),zone);
  var before=new CompanionService(db,moderation,clock);
  for(int target:List.of(2,3,5)){long id=before.ensureConversation(1,target);before.attend(1,id);before.attend(target,id);}
  assertEquals(85,score(1));
  var after=new CompanionService(db,moderation,java.time.Clock.offset(clock,java.time.Duration.ofSeconds(1)));
  long old=after.ensureConversation(1,2);after.attend(1,old);after.attend(2,old);assertEquals(85,score(1));
  long fresh=after.ensureConversation(1,6);after.attend(1,fresh);after.attend(6,fresh);assertEquals(87,score(1));
 }
 @Test void creditResponseUsesAnExplicitAnonymousFieldAllowlist()throws Exception{
  long id=ready();service.review(1,id,5,"私有评价原文");
  var response=mvc.perform(get("/api/companion/credit").header("Authorization","Bearer "+jwt.generateToken(2L))).andReturn().getResponse();
  assertEquals(200,response.getStatus());
  JsonNode data=json.readTree(response.getContentAsByteArray()).get("data");
  for(JsonNode event:data.get("events")){
   Set<String> fields=new HashSet<>();event.fieldNames().forEachRemaining(fields::add);
   assertEquals(Set.of("id","kind","delta","scoreAfter","createdAt"),fields);
  }
  assertFalse(response.getContentAsString().contains("私有评价原文"));
 }
 @Test void acceptedApplicationCreatesConversationButNotBuddyRelation()throws Exception{
  assertEquals(200,postCode(1,"/api/match/applications","{\"source\":\"PROFILE\",\"targetUserId\":2}"));
  assertEquals(200,postCode(2,"/api/match/applications/1/accept","{}"));
  assertEquals(1,count("companion_conversation"));
  assertEquals(0,count("buddy_relation"),"申请通过只建会话，搭子需从最近对话显式添加");
  assertFalse(service.isBuddy(1,2));
  assertTrue(service.buddies(1).isEmpty());
 }
 @Test void addBuddyIsIdempotentAndOnlyFromOwnConversation()throws Exception{
  long own=service.ensureConversation(1,2);
  long other=service.ensureConversation(3,4);
  assertEquals(403,postCode(1,"/api/companion/buddies","{\"conversationId\":"+other+"}"));
  assertEquals(200,postCode(1,"/api/companion/buddies","{\"conversationId\":"+own+"}"));
  assertEquals(200,postCode(1,"/api/companion/buddies","{\"conversationId\":"+own+"}"));
  assertEquals(1,count("buddy_relation"),"重复添加必须幂等");
  assertTrue(service.isBuddy(1,2));
  assertEquals(1,service.buddies(1).size());
  assertEquals(2L,((Number)service.buddies(1).get(0).get("userId")).longValue());
  assertTrue(service.buddies(3).isEmpty());
 }
 @Test void removeBuddyKeepsChatAndAllowsReadd()throws Exception{
  long id=pair();
  assertEquals(200,postCode(1,message(id),"{\"clientId\":\"buddy_keep_msg\",\"text\":\"明天见\"}"));
  assertEquals(200,postCode(1,"/api/companion/buddies","{\"conversationId\":"+id+"}"));
  assertEquals(200,mvc.perform(delete("/api/companion/buddies/2")
    .header("Authorization","Bearer "+jwt.generateToken(1L))).andReturn().getResponse().getStatus());
  assertEquals(0,count("buddy_relation"));
  assertFalse(service.isBuddy(1,2));
  assertTrue(service.buddies(1).isEmpty());
  assertEquals(1,count("companion_conversation"),"删除搭子不删除会话");
  assertEquals(1,count("companion_message"),"删除搭子不删除聊天消息（保留取证链路）");
  assertEquals(200,postCode(1,"/api/companion/buddies","{\"conversationId\":"+id+"}"));
  assertTrue(service.isBuddy(1,2),"解除后可重新添加");
 }
 @Test void buddyBookNoteAndGroupArePrivatePerSideAndPersisted()throws Exception{
  long id=service.ensureConversation(1,2);
  assertEquals(200,postCode(1,"/api/companion/buddies","{\"conversationId\":"+id+"}"));
  assertEquals("其他",service.buddies(1).get(0).get("groupName"));
  String path="/api/companion/buddies/2/note";
  assertEquals(200,putCode(1,path,"{\"note\":\"周三球场见\",\"groupName\":\"运动\"}"));
  assertEquals(200,putCode(2,"/api/companion/buddies/1/note","{\"note\":\"记得带水\",\"groupName\":\"学习\"}"));
  var mine=service.buddies(1).get(0);
  var theirs=service.buddies(2).get(0);
  assertEquals("周三球场见",mine.get("note"));assertEquals("运动",mine.get("groupName"));
  assertEquals("记得带水",theirs.get("note"));assertEquals("学习",theirs.get("groupName"));
  String profiles=mvc.perform(get("/api/companion/profiles/2").header("Authorization","Bearer "+jwt.generateToken(1L))).andReturn().getResponse().getContentAsString();
  assertFalse(profiles.contains("周三球场见"));assertFalse(profiles.contains("记得带水"));
 }
 @Test void buddyNoteBoundariesAndGhostCounterpartAreSafe()throws Exception{
  long id=service.ensureConversation(1,2);
  service.addBuddy(1,id);
  String path="/api/companion/buddies/2/note";
  assertEquals(400,putCode(1,path,json.writeValueAsString(Map.of("note","好".repeat(101),"groupName","运动"))));
  assertEquals(400,putCode(1,path,"{\"note\":\"正常\",\"groupName\":\"未知分组\"}"));
  assertEquals(404,putCode(1,"/api/companion/buddies/3/note","{\"note\":\"\",\"groupName\":\"运动\"}"));
  assertEquals(200,putCode(1,path,json.writeValueAsString(Map.of("note","好".repeat(100),"groupName","美食"))));
  assertEquals(100,String.valueOf(service.buddies(1).get(0).get("note")).codePointCount(0,String.valueOf(service.buddies(1).get(0).get("note")).length()));
  assertEquals(200,postCode(1,"/api/companion/buddies","{\"conversationId\":"+id+"}"),"重复添加必须幂等且保留备注");
  assertEquals("美食",service.buddies(1).get(0).get("groupName"));
  db.update("UPDATE users SET deleted=1 WHERE id=2");
  var response=mvc.perform(get("/api/companion/buddies").header("Authorization","Bearer "+jwt.generateToken(1L))).andReturn().getResponse();
  assertEquals(200,response.getStatus(),"对方注销不能让搭子簿白屏");
  var data=json.readTree(response.getContentAsByteArray()).get("data").get(0);
  assertEquals(true,data.get("unavailable").asBoolean());
  assertEquals("美食",data.get("groupName").asText());
  assertEquals("好".repeat(100),data.get("note").asText(),"对方注销后本人备注仍可读可编辑");
 }
 @Test void buddyGroupDefaultsFromAcceptedDemandScene()throws Exception{
  db.update("INSERT INTO buddy_demand(user_id,scene,event_time,location_address,status,deleted,created_at) VALUES(2,'运动',NOW(),'篮球场','OPEN',0,NOW())");
  assertEquals(200,postCode(1,"/api/match/applications","{\"source\":\"NEEDS\",\"targetUserId\":2,\"demandId\":1}"));
  assertEquals(200,postCode(2,"/api/match/applications/1/accept","{}"));
  long id=service.ensureConversation(1,2);
  service.addBuddy(1,id);
  assertEquals("运动",service.buddies(1).get(0).get("groupName"));
 }
 private List<Integer> concurrent(Callable<Integer> action)throws Exception{
  var pool=Executors.newFixedThreadPool(10);var barrier=new CyclicBarrier(10);List<Future<Integer>> jobs=new ArrayList<>();
  try{for(int i=0;i<10;i++)jobs.add(pool.submit(()->{barrier.await(10,TimeUnit.SECONDS);return action.call();}));List<Integer> result=new ArrayList<>();for(var job:jobs)result.add(job.get(20,TimeUnit.SECONDS));return result;}finally{pool.shutdownNow();}
 }
}
