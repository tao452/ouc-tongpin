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
 int count(String table){return db.queryForObject("SELECT COUNT(*) FROM "+table,Integer.class);}
 int score(long user){return ((Number)service.credit(user).get("score")).intValue();}
 long pair(){return service.ensureConversation(1,2);}
 long ready(){long id=pair();service.attend(1,id);service.attend(2,id);return id;}
 String review(long id){return "/api/companion/conversations/"+id+"/reviews";}
 String message(long id){return "/api/companion/conversations/"+id+"/messages";}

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
 @Test void duplicateReportsCannotFloodQueue(){long id=pair();service.ticket(1,"REPORT","CONVERSATION",id,"合成举报");assertThrows(ResponseStatusException.class,()->service.ticket(1,"REPORT","CONVERSATION",id,"重复举报"));assertEquals(1,count("companion_ticket"));}
 @Test void onlyAdminCanReadReportedConversationContext()throws Exception{
  long id=pair();service.send(1,id,"context-001","合成核查消息");service.attend(1,id);
  long ticket=service.ticket(1,"DISPUTE","CONVERSATION",id,"请求核查");
  String path="/api/admin/companion/tickets/"+ticket;
  assertEquals(403,mvc.perform(get(path).header("Authorization","Bearer "+jwt.generateToken(3L))).andReturn().getResponse().getStatus());
  var response=mvc.perform(get(path).header("Authorization","Bearer "+jwt.generateToken(20L))).andReturn().getResponse();
  assertEquals(200,response.getStatus());JsonNode data=json.readTree(response.getContentAsByteArray()).get("data");
  assertEquals(2,data.get("participants").size());assertEquals(1,data.get("attendance").size());
  assertEquals("合成核查消息",data.get("messages").get(0).get("content").asText());
  assertFalse(response.getContentAsString().contains("student_no"));
 }
 @Test void nullStatusFieldsAreClientError()throws Exception{assertEquals(400,mvc.perform(put("/api/companion/status").header("Authorization","Bearer "+jwt.generateToken(1L)).contentType(MediaType.APPLICATION_JSON).content("{}")).andReturn().getResponse().getStatus());}
 private List<Integer> concurrent(Callable<Integer> action)throws Exception{
  var pool=Executors.newFixedThreadPool(10);var barrier=new CyclicBarrier(10);List<Future<Integer>> jobs=new ArrayList<>();
  try{for(int i=0;i<10;i++)jobs.add(pool.submit(()->{barrier.await(10,TimeUnit.SECONDS);return action.call();}));List<Integer> result=new ArrayList<>();for(var job:jobs)result.add(job.get(20,TimeUnit.SECONDS));return result;}finally{pool.shutdownNow();}
 }
}
