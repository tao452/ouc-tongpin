package com.ouctongpin.apiserver.burn;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Set;

/**
 * 通用到期焚毁调度器（从已下线的 treehole BurnTask 抽出，模式保留）。
 *
 * <p>核心语义不变：Redis ZSet（score=到期时间）→ 定时扫描 → 每条独立事务提交 →
 * <b>先提交后确认</b>（DB 提交成功后才从队列移除，失败保留以便重试）。
 * 具体焚毁动作交给 {@link BurnHandler} 实现，避免与本调度器耦合——
 * #105 的 24h 状态将实现一个 handler 复用此框架，无需再写一套扫描逻辑。
 */
@Component
public class ExpiryBurnTask {
    @Autowired private StringRedisTemplate redisTemplate;
    @Autowired private TransactionTemplate transactions;
    @Autowired(required = false) private List<BurnHandler> handlers = List.of();

    @Scheduled(fixedRate = 10000)
    public void scanAndBurn() {
        if (handlers == null || handlers.isEmpty()) return;
        long now = System.currentTimeMillis();
        for (BurnHandler handler : handlers) {
            String queue = handler.queue();
            Set<String> ids = redisTemplate.opsForZSet().rangeByScore(queue, 0, now);
            if (ids == null || ids.isEmpty()) continue;
            for (String idStr : ids) {
                Long id;
                try { id = Long.parseLong(idStr); }
                catch (NumberFormatException e) { continue; } // 坏数据不阻塞其他条目
                // 每条独立事务；handler 抛异常则回滚，且下面的 remove 不执行 → 保留重试项。
                transactions.executeWithoutResult(status -> handler.burn(id));
                redisTemplate.opsForZSet().remove(queue, idStr);
            }
        }
    }
}
