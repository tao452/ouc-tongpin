package com.ouctongpin.apiserver.auth.controller;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

class CampusEmailTest {
    @Test void missingAuthorizationDoesNotConsumeQuotaOrSend() {
        var aliases = org.mockito.Mockito.mock(com.ouctongpin.apiserver.privacy.AnonymousIdGenerator.class);
        var controller = new CampusEmailController(null, null, aliases, "smtp.qq.com", 465,
                "test@example.org", "", "test@example.org", false);
        org.springframework.test.util.ReflectionTestUtils.setField(controller, "testRecipient", "");
        var error = assertThrows(ResponseStatusException.class, () -> controller.send(() -> "1",
                new CampusEmailController.Input("alias@stu.ouc.edu.cn", null)));
        assertEquals(502, error.getStatusCode().value());
    }
    @Test void acceptsStudentAliasesOnly() {
        assertEquals("test.name@stu.ouc.edu.cn", CampusEmailController.address(" Test.Name@STU.OUC.EDU.CN "));
        for (String bad : new String[]{"", "ab@ouc.edu.cn", "a..b@stu.ouc.edu.cn", "a@stu.ouc.edu.cn.invalid",
                "a@stu.ouc.edu.cn\r\nBcc: test@stu.ouc.edu.cn"}) {
            assertThrows(ResponseStatusException.class, () -> CampusEmailController.address(bad));
        }
    }
}
