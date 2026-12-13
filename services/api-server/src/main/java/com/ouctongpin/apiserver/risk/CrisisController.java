package com.ouctongpin.apiserver.risk;

import com.ouctongpin.apiserver.auth.config.CallerIdentity;
import com.ouctongpin.apiserver.common.Result;
import org.springframework.web.bind.annotation.*;
import java.security.Principal;
import java.util.Map;

/** /api/admin/** is restricted by the server-side role allowlist. */
@RestController
@RequestMapping("/api/admin/crisis")
public class CrisisController {
    private final CrisisAlertService service;
    public CrisisController(CrisisAlertService service) { this.service = service; }
    @GetMapping public Object list(@RequestParam(required=false) String status,
                                   @RequestParam(required=false) Integer level) {
        return Result.ok(service.list(status, level));
    }
    @GetMapping("/{id}") public Object detail(@PathVariable long id, Principal caller) {
        return Result.ok(service.detail(id, CallerIdentity.require(caller)));
    }
    public record Review(String action, String note) {}
    @PostMapping("/{id}/actions") public Object act(@PathVariable long id, @RequestBody Review request, Principal caller) {
        service.act(id, CallerIdentity.require(caller), request.action(), request.note());
        return Result.ok(Map.of("changed", 1));
    }
}
