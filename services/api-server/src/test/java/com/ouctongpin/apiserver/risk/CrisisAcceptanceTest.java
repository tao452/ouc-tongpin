package com.ouctongpin.apiserver.risk;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ouctongpin.apiserver.auth.config.*;
import com.ouctongpin.apiserver.common.GlobalExceptionHandler;
import com.ouctongpin.apiserver.companion.*;
import com.ouctongpin.apiserver.moderation.ModerationClient;
import com.sun.net.httpserver.HttpServer;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@SpringBootTest(classes=CrisisAcceptanceTest.TestApplication.class,properties={
 "spring.datasource.url=jdbc:h2:mem:crisis;MODE=MySQL;DATABASE_TO_UPPER=false;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000",
 "spring.datasource.driver-class-name=org.h2.Driver","spring.datasource.username=sa","spring.datasource.password=",
 "spring.sql.init.mode=never","jwt.secret=crisis-test-only-key-not-production-1234567890",
 "privacy.anonymous-id-secret=crisis-test-only-key-not-production-1234567890",
 "admin.allowed-user-ids=19,20","spring.main.banner-mode=off"})
@AutoConfigureMockMvc
class CrisisAcceptanceTest {
 @Configuration @EnableAutoConfiguration @MapperScan("com.ouctongpin.apiserver.**.mapper")
 @Import({SecurityConfig.class,JwtUtil.class,CrisisAlertService.class,CrisisController.class,
   ModerationClient.class,CompanionService.class,CompanionController.class,GlobalExceptionHandler.class})
 static class TestApplication {}
 static final String KEY="crisis-test-only-key-not-production-1234567890";
 static final HttpServer upstream=provider();
 static HttpServer provider(){
  try {
   HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
   server.createContext("/api/moderation/check",exchange->{
    String input=new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8);
    boolean blocked=input.contains("CI_BLOCK");
    String body=blocked ? "{\"passed\":false,\"normalized\":\"\",\"hits\":[{\"word\":\"AI:VIOLENCE\",\"level\":\"HIGH\"}]}"
      : "{\"passed\":true,\"normalized\":\"\",\"hits\":[]}";
    byte[] bytes=body.getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().set("Content-Type","application/json");
    exchange.sendResponseHeaders(200,bytes.length);
    exchange.getResponseBody().write(bytes);exchange.close();
   });
   server.start();return server;
  }catch(Exception e){throw new IllegalStateException(e);}
 }
 @DynamicPropertySource static void properties(DynamicPropertyRegistry registry){
  registry.add("moderation.base-url",()->"http://127.0.0.1:"+upstream.getAddress().getPort());
 }
 @AfterAll static void close(){upstream.stop(0);}
 @Autowired MockMvc mvc;
 @Autowired JdbcTemplate db;
 @Autowired JwtUtil jwt;
 @Autowired ObjectMapper json;
 @Autowired CrisisAlertService service;
 @Autowired PlatformTransactionManager transactions;
 @MockBean StringRedisTemplate redis;
 @BeforeEach void setup(){
  db.execute("DROP ALL OBJECTS");
  new ResourceDatabasePopulator(new ClassPathResource("auth-security-schema.sql"),
      new ClassPathResource("companion-schema.sql"),new ClassPathResource("crisis-schema.sql"))
      .execute(Objects.requireNonNull(db.getDataSource()));
  for(int id:new int[]{1,2,19,20}){
   db.update("INSERT INTO users(id,nickname,deleted) VALUES(?,?,0)",id,"合成同学"+id);
   db.update("INSERT INTO auth(user_id,student_no) VALUES(?,?)",id,"SYNTHETIC-"+id);
  }
 }
 String bearer(long user){return "Bearer "+jwt.generateToken(user);}
 long seed(){service.record(1,"STATUS","今晚我想自杀");return db.queryForObject("SELECT MAX(id) FROM crisis_alert",Long.class);}
 int count(){return db.queryForObject("SELECT COUNT(*) FROM crisis_alert",Integer.class);}
 int action(long user,long id,String action,String note)throws Exception{
  return mvc.perform(post("/api/admin/crisis/"+id+"/actions").header("Authorization",bearer(user))
    .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("action",action,"note",note))))
    .andReturn().getResponse().getStatus();
 }
 @Test void rejectedBusinessWriteStillPersistsEncryptedAlert()throws Exception{
  var response=mvc.perform(put("/api/companion/status").header("Authorization",bearer(1))
   .contentType(MediaType.APPLICATION_JSON)
   .content("{\"group\":\"MOOD\",\"mood\":\"有点累\",\"text\":\"今晚我想自杀CI_BLOCK\"}"))
   .andReturn().getResponse();
  assertEquals(422,response.getStatus());
  assertEquals(1,count());
  assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM user_status",Integer.class));
  String cipher=db.queryForObject("SELECT body_cipher FROM crisis_alert",String.class);
  assertFalse(cipher.contains("自杀"));
  assertEquals("今晚我想自杀CI_BLOCK",service.detail(1,20).get("text"));
  assertEquals("STATUS",db.queryForObject("SELECT source FROM crisis_alert",String.class));
 }
 @Test void riskHttpConcurrencyDoesNotStarveTheBusinessPool()throws Exception{
  var pool=Executors.newFixedThreadPool(14);
  try {
   List<Callable<Integer>> calls=new ArrayList<>();
   for(int i=0;i<14;i++) calls.add(()->mvc.perform(put("/api/companion/status")
     .header("Authorization",bearer(1)).contentType(MediaType.APPLICATION_JSON)
     .content("{\"group\":\"MOOD\",\"mood\":\"有点累\",\"text\":\"现在我想自杀CI_BLOCK\"}"))
     .andReturn().getResponse().getStatus());
   for(var result:pool.invokeAll(calls,20,TimeUnit.SECONDS))assertEquals(422,result.get());
   assertEquals(1,count());
   assertEquals(14,db.queryForObject("SELECT occurrences FROM crisis_alert",Integer.class));
  } finally {pool.shutdownNow();}
 }
 @Test void alertSurvivesOtherOuterTransactionRollback(){
  assertThrows(IllegalStateException.class,()->new TransactionTemplate(transactions).executeWithoutResult(tx->{
   seed();throw new IllegalStateException("synthetic rollback");
  }));
  assertEquals(1,count());
 }
 @Test void ordinaryTextHasNoAlert(){service.record(1,"PROFILE","周末一起打球");assertEquals(0,count());}
 @Test void simultaneousRetriesDeduplicateAndDoNotExtendRetention()throws Exception{
  seed();Object expiry=db.queryForObject("SELECT body_expires_at FROM crisis_alert",Object.class);
  var pool=Executors.newFixedThreadPool(6);
  try {
   List<Callable<Void>> calls=new ArrayList<>();
   for(int i=0;i<12;i++)calls.add(()->{service.record(1,"STATUS","今晚我想自杀");return null;});
   for(var future:pool.invokeAll(calls))future.get();
  }finally{pool.shutdownNow();}
  assertEquals(1,count());assertEquals(13,db.queryForObject("SELECT occurrences FROM crisis_alert",Integer.class));
  assertEquals(expiry,db.queryForObject("SELECT body_expires_at FROM crisis_alert",Object.class));
 }
 @Test void repeatedSignalInNextHourCreatesNewIncident(){
  var a=new CrisisAlertService(db,transactions,KEY,Clock.fixed(Instant.parse("2026-12-13T10:00:00Z"),ZoneOffset.UTC));
  var b=new CrisisAlertService(db,transactions,KEY,Clock.fixed(Instant.parse("2026-12-13T11:00:00Z"),ZoneOffset.UTC));
  a.record(1,"MESSAGE","我想伤害自己");b.record(1,"MESSAGE","我想伤害自己");
  assertEquals(2,count());
 }
 @Test void ciphertextExpiryIsEnforcedOnReadEvenBeforeCleanup(){
  long id=seed();
  db.update("UPDATE crisis_alert SET body_expires_at=DATEADD('SECOND',-1,CURRENT_TIMESTAMP)");
  var data=service.detail(id,20);
  assertEquals(true,data.get("bodyExpired"));assertNull(data.get("text"));
  service.expire();assertNull(db.queryForObject("SELECT body_cipher FROM crisis_alert",String.class));
 }
 @Test void retentionRemovesAuditAndMetadata(){
  long id=seed();service.detail(id,20);
  db.update("UPDATE crisis_alert SET created_at=DATEADD('DAY',-32,CURRENT_TIMESTAMP)");
  service.expire();assertEquals(0,count());
  assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM crisis_alert_audit",Integer.class));
 }
 @Test void unauthorizedCallersCannotListReadOrAct()throws Exception{
  long id=seed();
  assertEquals(401,mvc.perform(get("/api/admin/crisis")).andReturn().getResponse().getStatus());
  for(String path:List.of("/api/admin/crisis","/api/admin/crisis/"+id))
   assertEquals(403,mvc.perform(get(path).header("Authorization",bearer(1))).andReturn().getResponse().getStatus());
  assertEquals(403,action(1,id,"CLAIM","合成说明"));
  assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM crisis_alert_audit",Integer.class));
 }
 @Test void queueOnlyReturnsMinimalMetadataAndSupportsFilters()throws Exception{
  seed();
  var response=mvc.perform(get("/api/admin/crisis?status=OPEN&level=3").header("Authorization",bearer(20)))
   .andReturn().getResponse();
  assertEquals(200,response.getStatus());
  String body=response.getContentAsString(StandardCharsets.UTF_8);
  assertFalse(body.contains("自杀"));assertFalse(body.contains("cipher"));assertFalse(body.contains("dedupe"));
  assertEquals(3,json.readTree(body).path("data").get(0).path("level").asInt());
  assertTrue(json.readTree(body).path("data").get(0).path("bodyExpiresAt").asText().endsWith("+08:00"));
  assertEquals(400,mvc.perform(get("/api/admin/crisis?level=4").header("Authorization",bearer(20))).andReturn().getResponse().getStatus());
  assertEquals(400,mvc.perform(get("/api/admin/crisis?status=UNKNOWN").header("Authorization",bearer(20))).andReturn().getResponse().getStatus());
 }
 @Test void reviewLifecycleOwnershipAndAudit()throws Exception{
  long id=seed();
  assertEquals(409,action(20,id,"RESOLVE","尚未领取"));
  assertEquals(200,action(20,id,"CLAIM","合成复核开始"));
  assertEquals(409,action(19,id,"CLAIM","重复领取"));
  assertEquals(403,action(19,id,"RESOLVE","越权结案"));
  assertEquals(200,action(20,id,"DISMISS","合成场景为引用，排除"));
  assertEquals(409,action(20,id,"RESOLVE","重复结案"));
  assertEquals("DISMISSED",db.queryForObject("SELECT status FROM crisis_alert",String.class));
  assertEquals(2,db.queryForObject("SELECT COUNT(*) FROM crisis_alert_audit",Integer.class));
 }
 @Test void simultaneousClaimHasOneWinner()throws Exception{
  long id=seed();var pool=Executors.newFixedThreadPool(2);
  try {
   List<Callable<Integer>> calls=List.of(()->action(19,id,"CLAIM","甲"),()->action(20,id,"CLAIM","乙"));
   var statuses=new ArrayList<Integer>();for(var f:pool.invokeAll(calls))statuses.add(f.get());
   Collections.sort(statuses);assertEquals(List.of(200,409),statuses);
  }finally{pool.shutdownNow();}
 }
 @Test void boundariesReturn400Or404WithoutWriting()throws Exception{
  long id=seed();
  assertEquals(400,action(20,id,"CLAIM",""));
  assertEquals(400,action(20,id,"CLAIM","字".repeat(501)));
  assertEquals(400,action(20,id,"UNKNOWN","合成说明"));
  assertEquals(404,action(20,99999,"CLAIM","合成说明"));
  assertThrows(ResponseStatusException.class,()->service.record(1,null,"风险"));
  assertThrows(ResponseStatusException.class,()->service.record(1,"STATUS",""));
  assertThrows(ResponseStatusException.class,()->service.record(1,"STATUS","字".repeat(2001)));
  assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM crisis_alert_audit",Integer.class));
 }
 @Test void brokenEvidenceFailsClosedWithoutRawText()throws Exception{
  long id=seed();db.update("UPDATE crisis_alert SET body_cipher='broken' WHERE id=?",id);
  var response=mvc.perform(get("/api/admin/crisis/"+id).header("Authorization",bearer(20))).andReturn().getResponse();
  assertEquals(503,response.getStatus());assertFalse(response.getContentAsString().contains("broken"));
 }
}
