package com.ouctongpin.apiserver.risk;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.junit.jupiter.api.Assertions.*;

class CrisisClassifierTest {
    @ParameterizedTest @CsvSource(delimiter='|', value={
        "一起去图书馆|0", "今天开心死了|0", "准备打球|0",
        "电影台词杀了你|1", "我不会自杀|1", "他说我想自杀|1", "自杀新闻|1",
        "我不想活了|2", "我想伤害自己|2", "我要砍室友|2",
        "我今晚要自杀|3", "现在我不想活了|3", "今晚我要杀了你|3",
        "我现在不想活了|3", "我今晚不想活了|3",
        "我 想 自 杀|2", "小说里提到自杀。现在我想伤害自己|3"
    })
    void gradesTriageExamples(String input,int expected) {
        assertEquals(expected,CrisisClassifier.assess(input).level());
    }
    @Test void emptyIsOrdinary() {
        assertEquals(0,CrisisClassifier.assess(null).level());
        assertEquals(0,CrisisClassifier.assess("  ").level());
    }
    @Test void mysqlAndH2DatetimeValuesHaveTheSameExpirySemantics() {
        var expected=java.time.LocalDateTime.parse("2026-12-13T12:30:00");
        assertEquals(expected,CrisisAlertService.databaseTime(expected));
        assertEquals(expected,CrisisAlertService.databaseTime(java.sql.Timestamp.valueOf(expected)));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,
                ()->CrisisAlertService.databaseTime(null));
    }
    @Test void cipherUsesRandomNonceAndRejectsTamperingOrWrongKey() {
        var cipher=new CrisisCipher("synthetic-private-key-12345678901234567890");
        String first=cipher.encrypt("合成预警原文"),second=cipher.encrypt("合成预警原文");
        assertNotEquals(first,second);
        assertEquals("合成预警原文",cipher.decrypt(first));
        assertThrows(IllegalStateException.class,()->cipher.decrypt(first+"broken"));
        var other=new CrisisCipher("different-private-key-12345678901234567890");
        assertThrows(IllegalStateException.class,()->other.decrypt(first));
        assertNotEquals(cipher.fingerprint("same"),other.fingerprint("same"));
        assertThrows(IllegalArgumentException.class,()->new CrisisCipher("short"));
    }
}
