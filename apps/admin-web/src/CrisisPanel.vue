<template>
  <section class="table-card crisis-panel">
    <div class="table-heading">
      <div>
        <h2>危机预警 · 人工复核</h2>
        <p>优先查看 C3。等级仅用于安排复核顺序，处置结论由管理员确认。</p>
      </div>
      <div class="crisis-filters">
        <label>状态
          <select v-model="status" :disabled="busy" @change="refresh">
            <option value="">全部</option><option value="OPEN">待领取</option>
            <option value="IN_REVIEW">复核中</option><option value="RESOLVED">已结案</option>
            <option value="DISMISSED">已排除</option>
          </select>
        </label>
        <label>等级
          <select v-model="level" :disabled="busy" @change="refresh">
            <option value="">全部</option><option value="3">C3 紧急复核</option>
            <option value="2">C2 优先复核</option><option value="1">C1 核对语境</option>
          </select>
        </label>
      </div>
    </div>
    <p v-if="error" class="error-banner" role="alert">{{ error }}</p>
    <p v-if="busy" class="crisis-notice" role="status">正在读取预警工单…</p>
    <div class="table-scroll">
      <table>
        <thead><tr><th>编号 / 等级</th><th>来源 / 同学</th><th>状态 / 次数</th><th>最近触发（北京时间）</th><th>操作</th></tr></thead>
        <tbody>
          <tr v-for="row in rows" :key="row.id">
            <td><strong>#{{ row.id }}</strong> <span :class="['crisis-level', 'level-' + row.level]">C{{ row.level }}</span></td>
            <td>{{ sources[row.source] || row.source }}<small>同学 #{{ row.actorId }}</small></td>
            <td>{{ states[row.status] }}<small>{{ row.occurrences }} 次触发</small></td>
            <td>{{ time(row.lastSeenAt) }}</td>
            <td><button class="secondary-button" :disabled="busy" @click="open(row)">查看并复核</button></td>
          </tr>
          <tr v-if="!busy && !rows.length"><td colspan="5" class="crisis-notice">当前筛选下暂无预警工单</td></tr>
        </tbody>
      </table>
    </div>
    <p class="crisis-notice">列表最多展示最新 200 条，按等级优先排序。查看原文和提交结论都会留痕。</p>
    <section v-if="selected" class="crisis-detail" aria-label="预警工单详情">
      <div class="table-heading">
        <h3>#{{ selected.id }} · {{ states[selected.status] }}</h3>
        <button class="secondary-button" :disabled="busy" @click="close">关闭详情</button>
      </div>
      <p>原文保留至 {{ time(selected.bodyExpiresAt) }}，到期后不可读取。</p>
      <p v-if="detail?.bodyExpired" class="muted">原文已到期清理，仍可查看处置记录。</p>
      <blockquote v-else-if="detail" class="crisis-text">{{ detail.text }}</blockquote>
      <p v-else class="muted">正在读取详情…</p>
      <form v-if="detail && ['OPEN', 'IN_REVIEW'].includes(selected.status)" @submit.prevent="submit">
        <label for="crisis-note">复核说明（1–500 字，请勿复制原文或填写联系方式）</label>
        <textarea id="crisis-note" v-model="note" rows="3" maxlength="500" required />
        <div class="crisis-form-actions">
          <label>操作
            <select v-model="action" :disabled="busy">
              <option v-if="selected.status === 'OPEN'" value="CLAIM">领取工单</option>
              <template v-else><option value="RESOLVE">完成复核并结案</option><option value="DISMISS">核对语境后排除</option></template>
            </select>
          </label>
          <button class="primary-button" :disabled="busy || !note.trim() || [...note].length > 500">提交复核记录</button>
        </div>
        <p class="muted">结案或排除仅限领取人操作；本操作不会自动封禁、扣分或对外联系。</p>
      </form>
      <h3>查看与处置记录</h3>
      <ul v-if="detail" class="crisis-audit">
        <li v-for="(entry, index) in detail.audit" :key="index">
          {{ time(entry.createdAt) }} · 管理员 #{{ entry.adminId }} · {{ actions[entry.action] || entry.action }}
          <p v-if="entry.note">{{ entry.note }}</p>
        </li>
      </ul>
    </section>
  </section>
</template>
<script setup>
import { ref, onMounted } from "vue";
const props = defineProps({ token: { type: String, required: true } });
const emit = defineEmits(["unauthorized"]);
const rows = ref([]), status = ref("OPEN"), level = ref("");
const busy = ref(false), error = ref(""), selected = ref(null), detail = ref(null);
const note = ref(""), action = ref("CLAIM");
const states = { OPEN: "待领取", IN_REVIEW: "复核中", RESOLVED: "已结案", DISMISSED: "已排除" };
const sources = { PROFILE: "个人简介", NEED: "搭子需求", APPLICATION: "申请附言", STATUS: "临时状态", MESSAGE: "聊天消息", REVIEW: "履约评价", REPORT: "举报说明" };
const actions = { VIEW: "查看原文", CLAIM: "领取", RESOLVE: "结案", DISMISS: "排除" };
const time = (value) => value ? new Date(value).toLocaleString("zh-CN", {
  timeZone: "Asia/Shanghai", hour12: false,
}) : "—";
async function api(path = "", data) {
  const response = await fetch("/api/admin/crisis" + path, {
    method: data ? "POST" : "GET",
    headers: { "Content-Type": "application/json", Authorization: "Bearer " + props.token },
    body: data ? JSON.stringify(data) : undefined,
  });
  // 读接口只校验管理员身份。处置接口还可能因并非领取人返回 403。
  if (response.status === 401 || (response.status === 403 && !data)) {
    emit("unauthorized");
    throw new Error(response.status === 401 ? "请重新登录" : "无权访问");
  }
  let body;
  try { body = await response.json(); } catch { throw new Error("预警服务暂未响应，请稍后重试"); }
  if (!response.ok) {
    throw new Error(body.message || "预警服务暂不可用");
  }
  return body.data;
}
function close() { selected.value = null; detail.value = null; note.value = ""; }
async function refresh() {
  if (busy.value) return;
  busy.value = true; error.value = ""; close();
  try { rows.value = await api("?" + new URLSearchParams({ ...(status.value ? { status: status.value } : {}), ...(level.value ? { level: level.value } : {}) })); }
  catch (e) { rows.value = []; error.value = e.message; }
  finally { busy.value = false; }
}
async function open(row) {
  if (busy.value) return;
  busy.value = true; error.value = ""; close(); selected.value = row;
  action.value = row.status === "OPEN" ? "CLAIM" : "RESOLVE";
  try { detail.value = await api("/" + row.id); }
  catch (e) { error.value = e.message; close(); }
  finally { busy.value = false; }
}
async function submit() {
  if (busy.value || !note.value.trim() || [...note.value].length > 500) return;
  busy.value = true; error.value = "";
  try {
    await api("/" + selected.value.id + "/actions", { action: action.value, note: note.value.trim() });
    busy.value = false;
    await refresh();
  } catch (e) { error.value = e.message; }
  finally { busy.value = false; }
}
onMounted(refresh);
defineExpose({ refresh });
</script>
<style scoped>
.crisis-filters, .crisis-form-actions { display: flex; gap: 16px; align-items: center; flex-wrap: wrap; }
.crisis-panel select { margin: 6px; padding: 8px; border: 1px solid #b9cad7; border-radius: 8px; background: white; color: #243a4b; }
.crisis-notice { padding: 16px 24px; color: #60798a; }
.crisis-level { border-radius: 5px; padding: 4px 9px; background: #e5eef8; color: #284b74; }
.level-3 { background: #ffe1de; color: #9c2c28; }
.level-2 { background: #fff0cc; color: #795000; }
.crisis-detail { margin: 16px 24px 24px; padding: 24px; border: 1px solid #ccdae5; border-radius: 12px; }
.crisis-text { margin: 16px 0; padding: 16px; background: #f3f7fa; white-space: pre-wrap; overflow-wrap: anywhere; }
.crisis-detail textarea { display: block; width: 100%; margin: 10px 0; }
.crisis-audit { padding-left: 24px; overflow-wrap: anywhere; }
.crisis-audit li { margin: 12px 0; }
</style>
