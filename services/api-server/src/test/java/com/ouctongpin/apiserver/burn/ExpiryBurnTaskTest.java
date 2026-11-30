package com.ouctongpin.apiserver.burn;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 通用焚毁框架语义：每条独立事务；handler 成功后才确认队列项；
 * handler 抛异常则不确认（保留重试），且不阻塞其他条目。
 * 不依赖任何具体业务表——树洞业务已下线，#105 状态将复用此框架。
 */
class ExpiryBurnTaskTest {
    private static final String QUEUE = "status:burn_queue";
    private StringRedisTemplate redis;
    private ZSetOperations<String, String> zset;
    private TransactionTemplate transactions;
    private ExpiryBurnTask task;
    private BurnHandler handler;

    @BeforeEach @SuppressWarnings("unchecked")
    void setup() {
        redis = mock(StringRedisTemplate.class);
        zset = mock(ZSetOperations.class);
        when(redis.opsForZSet()).thenReturn(zset);
        // 真事务模板：这里用"直接执行"语义即可验证调用顺序，异常自然冒泡。
        transactions = mock(TransactionTemplate.class);
        doAnswer(invocation -> {
            java.util.function.Consumer<org.springframework.transaction.TransactionStatus> op =
                    invocation.getArgument(0);
            op.accept(mock(org.springframework.transaction.TransactionStatus.class));
            return null;
        }).when(transactions).executeWithoutResult(any());
        handler = mock(BurnHandler.class);
        when(handler.queue()).thenReturn(QUEUE);
        task = new ExpiryBurnTask();
        org.springframework.test.util.ReflectionTestUtils.setField(task, "redisTemplate", redis);
        org.springframework.test.util.ReflectionTestUtils.setField(task, "transactions", transactions);
        org.springframework.test.util.ReflectionTestUtils.setField(task, "handlers", List.of(handler));
    }

    @Test void committedItemIsAcknowledgedAfterBurn() {
        when(zset.rangeByScore(eq(QUEUE), anyDouble(), anyDouble())).thenReturn(Set.of("42"));
        task.scanAndBurn();
        verify(handler).burn(42L);
        verify(zset).remove(QUEUE, "42");
    }

    @Test void handlerFailureKeepsRetryEntry() {
        when(zset.rangeByScore(eq(QUEUE), anyDouble(), anyDouble())).thenReturn(Set.of("42"));
        doThrow(new IllegalStateException("synthetic")).when(handler).burn(42L);
        assertThrows(IllegalStateException.class, () -> task.scanAndBurn());
        verify(zset, never()).remove(anyString(), any());
    }

    @Test void badEntryDoesNotBlockOthers() {
        when(zset.rangeByScore(eq(QUEUE), anyDouble(), anyDouble())).thenReturn(Set.of("not-a-number", "43"));
        task.scanAndBurn();
        verify(handler).burn(43L);
        verify(zset).remove(QUEUE, "43");
        verify(zset, never()).remove(QUEUE, "not-a-number");
    }

    @Test void noHandlersIsSafeNoop() {
        org.springframework.test.util.ReflectionTestUtils.setField(task, "handlers", List.of());
        assertDoesNotThrow(() -> task.scanAndBurn());
        verifyNoInteractions(zset);
    }
}
