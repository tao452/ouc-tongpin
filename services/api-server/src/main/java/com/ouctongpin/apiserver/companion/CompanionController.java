package com.ouctongpin.apiserver.companion;

import com.fasterxml.jackson.databind.JsonNode;
import com.ouctongpin.apiserver.auth.config.CallerIdentity;
import com.ouctongpin.apiserver.common.Result;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.HttpStatus;
import java.security.Principal;
import java.util.*;

@RestController @RequestMapping("/api/companion")
public class CompanionController {
    private final CompanionService service;
    public CompanionController(CompanionService service){this.service=service;}
    private long uid(Principal p){return CallerIdentity.require(p);}
    public record StatusInput(String group,String mood,String text){}
    public record MessageInput(String clientId,String text){}
    public record ReviewInput(JsonNode rating,String text){}
    public record TicketInput(String type,String objectType,long objectId,String reason){}
    public record BuddyAddInput(Long conversationId){}
    public record BuddyNoteInput(String note,String groupName){}
    @GetMapping("/status-words") public Object words(){return Result.ok(CompanionService.STATUS_WORDS);}
    @GetMapping("/statuses") public Object statuses(Principal p){return Result.ok(service.statusFeed(uid(p)));}
    @GetMapping("/me") public Object me(Principal p){return Result.ok(service.profile(uid(p)));}
    @GetMapping("/profiles/{id}") public Object profile(@PathVariable long id){return Result.ok(service.profile(id));}
    @PutMapping("/status") public Object status(@RequestBody StatusInput body,Principal p){
        return Result.ok(service.setStatus(uid(p),body.group(),body.mood(),body.text()));}
    @DeleteMapping("/status") public Object clear(Principal p){service.clearStatus(uid(p));return Result.ok(null);}
    @GetMapping("/credit") public Object credit(Principal p){return Result.ok(Map.of("summary",service.credit(uid(p)),"events",service.creditHistory(uid(p))));}
    @GetMapping("/conversations") public Object conversations(Principal p){return Result.ok(service.conversations(uid(p)));}
    @GetMapping("/buddies") public Object buddies(Principal p){return Result.ok(service.buddies(uid(p)));}
    @PostMapping("/buddies") public Object addBuddy(@RequestBody BuddyAddInput body,Principal p){
        return Result.ok(service.addBuddy(uid(p),body.conversationId()));}
    @DeleteMapping("/buddies/{targetUserId}") public Object removeBuddy(@PathVariable long targetUserId,Principal p){
        service.removeBuddy(uid(p),targetUserId);return Result.ok(null);}
    @PutMapping("/buddies/{targetUserId}/note") public Object updateBuddyNote(@PathVariable long targetUserId,
        @RequestBody BuddyNoteInput body,Principal p){
        return Result.ok(service.updateBuddyNote(uid(p),targetUserId,body.note(),body.groupName()));}
    @GetMapping("/conversations/{id}") public Object conversation(@PathVariable long id,Principal p){return Result.ok(service.conversation(uid(p),id));}
    @GetMapping("/conversations/{id}/messages") public Object messages(@PathVariable long id,@RequestParam(defaultValue="0") long after,Principal p){return Result.ok(service.messages(uid(p),id,after));}
    @PostMapping("/conversations/{id}/messages") public Object send(@PathVariable long id,@RequestBody MessageInput body,Principal p){return Result.ok(Map.of("id",service.send(uid(p),id,body.clientId(),body.text())));}
    @PostMapping("/conversations/{id}/attendance") public Object attend(@PathVariable long id,Principal p){return Result.ok(service.attend(uid(p),id));}
    @PostMapping("/conversations/{id}/reviews") public Object review(@PathVariable long id,@RequestBody ReviewInput body,Principal p){
        CompanionService.require(body.rating()!=null && body.rating().isIntegralNumber() && body.rating().canConvertToInt(),HttpStatus.BAD_REQUEST,"评分必须为1到5的整数");
        return Result.ok(service.review(uid(p),id,body.rating().intValue(),body.text()));}
    @PostMapping("/tickets") public Object ticket(@RequestBody TicketInput body,Principal p){return Result.ok(Map.of("id",service.ticket(uid(p),body.type(),body.objectType(),body.objectId(),body.reason())));}
    @PostMapping("/applications/{id}/reject") public Object reject(@PathVariable long id,Principal p){service.rejectApplication(uid(p),id);return Result.ok(null);}
}
