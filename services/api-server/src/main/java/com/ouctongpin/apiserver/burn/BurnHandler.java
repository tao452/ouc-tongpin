package com.ouctongpin.apiserver.burn;

/**
 * 临时内容的焚毁处理器。具体业务（如 #105 的 24h 状态）实现此接口，
 * 由通用 {@link ExpiryBurnTask} 统一调度，不重复造扫描/事务轮子。
 *
 * <p>{@link #burn(Long)} 在事务内执行；抛异常会导致该条回滚并保留队列项以便重试。
 */
public interface BurnHandler {
    /** 该处理器负责的 Redis ZSet 队列名，score = 到期时间戳（毫秒）。 */
    String queue();

    /** 在事务内对到期 id 执行焚毁（如清空状态字段 / 删除记录）。 */
    void burn(Long id);
}
