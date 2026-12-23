<template>
  <div v-if="!authenticated" class="login-shell">
    <div class="login-card">
      <div class="mark">同</div>
      <p class="overline">OUC TONGPIN · OPERATIONS</p>
      <h1>搭子运营后台</h1>
      <p class="muted">守护每一次真诚的校园相遇</p>
      <label>管理员访问令牌</label
      ><input
        v-model="tokenInput"
        type="password"
        placeholder="输入已授权管理员的登录令牌"
        @keyup.enter="loginToken"
      /><button class="primary-button" :disabled="loading" @click="loginToken">
        进入运营后台 →</button
      ><button
        v-if="localHost"
        class="secondary-button"
        :disabled="loading"
        @click="loginLocal"
      >
        本地体验账号登录（无需令牌）
      </button>
      <p v-if="error" class="error">{{ error }}</p>
      <small>没有令牌？本地/局域网演示可直接点上方体验登录；权限仍由服务端白名单校验，普通同学无法进入。</small>
    </div>
  </div>
  <div v-else class="ops-app">
    <aside class="sidebar">
      <div class="side-brand">
        <span class="mark">同</span>
        <div>OUC 同频<small>搭子运营后台</small></div>
      </div>
      <p class="side-label">工作空间</p>
      <button
        v-for="item in menus"
        :key="item.key"
        :class="['nav-item', { active: current === item.key }]"
        @click="select(item.key)"
      >
        <span>{{ item.icon }}</span
        >{{ item.name
        }}<span
          v-if="item.key === 'REPORT' && summary.reports"
          class="nav-count"
          >{{ summary.reports }}</span
        >
      </button>
      <div class="side-footer">
        <span class="online-dot"></span> 服务端授权管理员<button
          @click="logout"
        >
          退出登录 ↗
        </button>
      </div>
    </aside>
    <main class="main">
      <header>
        <div>
          <p class="overline">CAMPUS COMPANION OPERATIONS</p>
          <h1>{{ title }}</h1>
          <p class="muted">真实业务数据 · 每次处置都有记录</p>
        </div>
        <button class="refresh" :disabled="loading" @click="refresh">
          ↻ 刷新数据
        </button>
      </header>
      <div v-if="error" class="error-banner" role="alert">{{ error }}</div>
      <section class="stats">
        <article v-for="stat in stats" :key="stat.name" class="stat-card">
          <div :class="['stat-icon', stat.color]">{{ stat.icon }}</div>
          <div>
            <span>{{ stat.name }}</span
            ><strong>{{ summary[stat.key] ?? "—" }}</strong>
          </div>
        </article>
      </section>
      <CrisisPanel v-if="current === 'CRISIS'" ref="crisisPanel" :token="token" @unauthorized="crisisUnauthorized" />
      <section v-else class="table-card">
        <div class="table-heading">
          <div>
            <h2>{{ tableTitle }}</h2>
            <p>
              {{
                current === "CREDIT"
                  ? "查看同学信用，分值由履约事件自动积累"
                  : current === "AUDIT"
                    ? "记录管理员、对象、操作及处置原因"
                    : "核对内容与上下文后再处理，避免误伤正常邀约"
              }}
            </p>
          </div>
          <input
            v-model="query"
            class="search"
            placeholder="搜索内容 / 同学编号…"
          />
        </div>
        <div class="table-scroll">
          <table>
            <thead>
              <tr>
                <th>编号</th>
                <th>{{ current === "CREDIT" ? "同学" : "类型 / 活动" }}</th>
                <th>{{ current === "CREDIT" ? "信用分" : "内容摘要" }}</th>
                <th>状态</th>
                <th>操作</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="row in filtered" :key="row.id">
                <td class="muted">#{{ row.id }}</td>
                <td>
                  <strong>{{ humanValue("title", row.title) }}</strong
                  ><small v-if="row.userId">同学 #{{ row.userId }}</small>
                </td>
                <td class="content-cell">
                  {{
                    current === "CREDIT" ? row.score : row.content || "无附言"
                  }}
                </td>
                <td>
                  <span
                    class="status-pill"
                    :class="{
                      closed: row.deleted || row.status === 'DISMISSED',
                    }"
                    >{{ stateText(row) }}</span
                  >
                </td>
                <td class="actions">
                  <template v-if="['NEED', 'APPLICATION'].includes(current)"
                    ><button
                      v-if="!row.deleted"
                      class="reject"
                      @click="openAction(row, 'HIDE')"
                    >
                      下架</button
                    ><button
                      v-else
                      class="approve"
                      @click="openAction(row, 'RESTORE')"
                    >
                      恢复
                    </button></template
                  ><button
                    v-if="current === 'STATUS'"
                    class="reject"
                    @click="openAction(row, 'HIDE')"
                  >
                    移除状态</button
                  ><template
                    v-if="
                      ['REPORT', 'DISPUTE'].includes(current) &&
                      row.status === 'OPEN'
                    "
                    ><button
                      class="approve"
                      @click="openAction(row, 'RESOLVE')"
                    >
                      结案</button
                    ><button class="reject" @click="openAction(row, 'DISMISS')">
                      驳回</button
                    ><button
                      v-if="current === 'DISPUTE'"
                      class="reject"
                      @click="openAction(row, 'NO_SHOW')"
                    >
                      核实失约
                    </button></template
                  ><button class="detail" @click="openDetail(row)">
                    查看详情
                  </button>
                </td>
              </tr>
              <tr v-if="!filtered.length">
                <td colspan="5" class="empty">
                  {{ loading ? "正在读取业务数据…" : "暂无符合条件的记录" }}
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <div class="table-footer">
          当前显示 {{ filtered.length }} 条 · 最近 {{ rows.length }} 条记录
        </div>
      </section>
      <footer>OUC 同频 · 让校园连接更可信</footer>
    </main>
    <div v-if="actionRow" class="modal-mask">
      <form class="dialog" @submit.prevent="submitAction">
        <h2>{{ actionNames[action] }} #{{ actionRow.id }}</h2>
        <p class="muted">请填写核查依据，操作将写入处置日志。</p>
        <p v-if="action === 'NO_SHOW'" class="error">
          核实后对被投诉搭子扣除5分；同一工单仅生效一次。
        </p>
        <textarea
          v-model="reason"
          maxlength="500"
          required
          placeholder="具体原因及处理依据…"
        />
        <p v-if="actionError" class="error">{{ actionError }}</p>
        <div class="dialog-actions">
          <button
            type="button"
            class="secondary-button"
            @click="actionRow = null"
          >
            取消</button
          ><button class="primary-button" :disabled="acting || !reason.trim()">
            {{ acting ? "正在处理…" : "确认处置" }}
          </button>
        </div>
      </form>
    </div>
    <div v-if="detail" class="modal-mask">
      <div class="dialog">
        <h2>记录详情 #{{ detail.id }}</h2>
        <dl>
          <template v-for="(value, key) in detail" :key="key"
            ><dt>{{ fieldNames[key] || key }}</dt>
            <dd>{{ humanValue(key, value) }}</dd></template
          >
        </dl>
        <section v-if="detailContext" class="case-context">
          <h3>核查上下文</h3>
          <p v-if="detailContext.participants">
            参与同学：{{
              detailContext.participants.map((p) => p.nickname).join(" / ")
            }}
          </p>
          <p v-if="detailContext.attendance">
            到场确认：{{
              detailContext.attendance.length
                ? detailContext.attendance
                    .map(
                      (p) =>
                        p.nickname +
                        " · " +
                        humanValue("confirmedAt", p.confirmedAt),
                    )
                    .join("；")
                : "暂无到场确认记录"
            }}
          </p>
          <div
            v-for="(message, index) in detailContext.messages"
            :key="index"
            class="context-message"
          >
            <small
              >{{ message.nickname }} ·
              {{ humanValue("createdAt", message.createdAt) }}</small
            >
            <p>{{ message.content }}</p>
          </div>
          <div v-for="(content, index) in detailContext.content" :key="index">
            <dl>
              <template v-for="(value, key) in content" :key="key"
                ><dt>{{ fieldNames[key] || key }}</dt>
                <dd>{{ humanValue(key, value) }}</dd></template
              >
            </dl>
          </div>
          <p
            v-if="detailContext.content && !detailContext.content.length"
            class="muted"
          >
            关联内容已删除或状态已到期。
          </p>
        </section>
        <p v-if="detailError" class="error">{{ detailError }}</p>
        <button class="primary-button" @click="detail = null">关闭</button>
      </div>
    </div>
  </div>
</template>
<script setup>
import { ref, computed, onMounted } from "vue";
import CrisisPanel from "./CrisisPanel.vue";
const crisisPanel = ref(null);
const token = ref(localStorage.getItem("ouc_ops_token") || "");
// 退出或开始新登录后，旧请求不能恢复后台、写回令牌或影响新会话。
let session = 0;
const tokenInput = ref(""),
  authenticated = ref(false),
  loading = ref(false),
  error = ref("");
const current = ref("NEED"),
  rows = ref([]),
  summary = ref({}),
  query = ref("");
const actionRow = ref(null),
  action = ref(""),
  reason = ref(""),
  acting = ref(false),
  actionError = ref(""),
  detail = ref(null);
const detailContext = ref(null),
  detailError = ref("");
// 本地与局域网私有地址显示「本地体验账号登录」；公网域名仍只接受管理员令牌。
// 服务端是唯一授权方：体验账号也必须命中 ADMIN_USER_IDS 白名单才能拿到管理权限。
const localHost = /^(localhost|127\.0\.0\.1|0\.0\.0\.0|10\.\d+\.\d+\.\d+|192\.168\.\d+\.\d+|172\.(1[6-9]|2\d|3[01])\.\d+\.\d+)$/.test(
  location.hostname
);
const menus = [
  { key: "NEED", name: "需求管理", icon: "▤" },
  { key: "APPLICATION", name: "申请文案", icon: "▧" },
  { key: "STATUS", name: "临时状态", icon: "◉" },
  { key: "REPORT", name: "举报处理", icon: "⚑" },
  { key: "DISPUTE", name: "履约纠纷", icon: "⚖" },
  { key: "CREDIT", name: "用户信用", icon: "♧" },
  { key: "AUDIT", name: "处置日志", icon: "▥" },
  { key: "CRISIS", name: "危机预警", icon: "⚑" },
];
const stats = [
  { key: "needs", name: "开放需求", icon: "▤", color: "sky" },
  { key: "applications", name: "搭子申请", icon: "↗", color: "gold" },
  { key: "reports", name: "待处理举报", icon: "⚑", color: "coral" },
  { key: "matches", name: "成功匹配", icon: "♧", color: "mint" },
  { key: "attended", name: "双方已到场", icon: "✓", color: "mint" },
  { key: "fulfillmentRate", name: "履约率(%)", icon: "◎", color: "mint" },
];
const actionNames = {
  HIDE: "移除内容",
  RESTORE: "恢复内容",
  RESOLVE: "处理并结案",
  DISMISS: "驳回工单",
  NO_SHOW: "核实失约",
};
const title = computed(() =>
  current.value === "NEED"
    ? "需求审核与运营总览"
    : menus.find((x) => x.key === current.value)?.name,
);
const tableTitle = computed(
  () =>
    menus.find((x) => x.key === current.value)?.name +
    " · " +
    rows.value.length,
);
const filtered = computed(() =>
  rows.value.filter((r) =>
    JSON.stringify(r).toLowerCase().includes(query.value.toLowerCase()),
  ),
);
async function api(path, method = "GET", data) {
  const started = session;
  const response = await fetch("/api/admin/companion" + path, {
    method,
    headers: {
      "Content-Type": "application/json",
      Authorization: "Bearer " + token.value,
    },
    body: data ? JSON.stringify(data) : undefined,
  });
  if (response.status === 401 || response.status === 403) {
    const message = response.status === 401 ? "登录已失效，请重新登录" : "无权访问";
    if (started === session) {
      logout();
      error.value = message;
    }
    throw new Error(message);
  }
  const result = await response.json();
  if (!response.ok) throw new Error(result.message || "请求失败");
  return result.data;
}
const fieldNames = {
  id: "记录编号",
  userId: "同学编号",
  title: "类型 / 活动",
  content: "内容",
  status: "业务状态",
  deleted: "是否下架",
  createdAt: "创建时间",
  expiresAt: "失效时间",
  resolution: "处理结论",
  score: "信用分",
  objectId: "关联对象",
  action: "处置动作",
  scene: "活动类型",
  remark: "活动说明",
  mood: "状态词",
  text: "状态文案",
};
function humanValue(key, value) {
  if (value == null) return "—";
  if (key === "deleted") return value ? "已下架" : "可见";
  if (key.endsWith("At")) return String(value).replace("T", " ");
  return (
    {
      CONVERSATION: "对话",
      NEED: "搭子需求",
      STATUS: "临时状态",
      PROFILE: "画像申请",
      NEEDS: "需求申请",
      OPEN: "开放",
      PENDING: "等待回应",
      ACCEPTED: "已接受",
      REJECTED: "已婉拒",
      RESOLVED: "已结案",
      DISMISSED: "已驳回",
      ...actionNames,
    }[value] || value
  );
}
async function openDetail(row) {
  const started = session;
  detail.value = row;
  detailContext.value = null;
  detailError.value = "";
  if (!["REPORT", "DISPUTE"].includes(current.value)) return;
  try {
    const context = await api("/tickets/" + row.id);
    if (started === session && detail.value?.id === row.id) detailContext.value = context;
  } catch (e) {
    if (started === session && detail.value?.id === row.id) detailError.value = e.message;
  }
}
function stateText(row) {
  if (current.value === "NEED" && !row.deleted)
    return row.status === "OPEN" ? "招募中" : "已关闭";
  if (row.deleted) return "已下架";
  return (
    {
      OPEN: "待处理",
      PENDING: "待回应",
      ACCEPTED: "已接受",
      REJECTED: "已婉拒",
      RESOLVED: "已结案",
      DISMISSED: "已驳回",
    }[row.status] ||
    row.action ||
    (current.value === "CREDIT"
      ? "信用记录"
      : current.value === "STATUS"
        ? "展示中"
        : "可见")
  );
}
async function refresh() {
  const started = session;
  if (current.value === "CRISIS" && authenticated.value) {
    await crisisPanel.value?.refresh();
    return;
  }
  loading.value = true;
  error.value = "";
  try {
    const [s, r] = await Promise.all([
      api("/summary"),
      api("/items?type=" + current.value),
    ]);
    if (started !== session) return;
    summary.value = s;
    rows.value = r;
    authenticated.value = true;
    localStorage.setItem("ouc_ops_token", token.value);
  } catch {
    if (started !== session) return;
    error.value = "运营数据接口暂未响应，请确认后端服务已启动后重试。";
    summary.value = {};
    rows.value = [];
  } finally {
    if (started === session) loading.value = false;
  }
}
async function select(key) {
  current.value = key;
  query.value = "";
  if (key === "CRISIS") return;
  await refresh();
}
async function loginToken() {
  if (loading.value) return;
  session++;
  token.value = tokenInput.value.trim();
  tokenInput.value = "";
  await refresh();
}

async function loginLocal() {
  if (loading.value) return;
  const started = ++session;
  loading.value = true;
  error.value = "";
  try {
    const response = await fetch("/api/auth/login", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ code: "local-buddy-admin" }),
    });
    if (started !== session) return;

    // 服务端仍是唯一授权方：401/403 直接拒绝，不做任何前端降级放行。
    if (response.status === 401 || response.status === 403) {
      logout();
      error.value = "无权访问：服务端 ADMIN_USER_IDS 未包含本地体验账号";
      return;
    }

    const contentType = response.headers.get("content-type");
    if (!contentType || !contentType.includes("application/json")) {
      throw new Error("运营数据接口暂未响应，请确认后端服务已启动后重试");
    }

    const result = await response.json();
    if (started !== session) return;
    if (!response.ok) throw new Error(result.message || "本地登录失败");

    token.value = result.token;
    await refresh();
  } catch (e) {
    if (started !== session) return;
    // 后端未就绪/网络异常只给出提示并停留在登录页，不使用假令牌进入后台。
    const unauthorized = /401|403|无权|Unauthorized/i.test(e?.message || "");
    authenticated.value = false;
    error.value = unauthorized
      ? "无权访问"
      : e?.message || "运营数据接口暂未响应，请确认后端服务已启动后重试";
  } finally {
    if (started === session) loading.value = false;
  }
}
function logout() {
  session++;
  localStorage.removeItem("ouc_ops_token");
  token.value = "";
  tokenInput.value = "";
  authenticated.value = false;
  loading.value = false;
  acting.value = false;
  current.value = "NEED";
  query.value = "";
  error.value = "";
  rows.value = [];
  summary.value = {};
  detail.value = null;
  detailContext.value = null;
  detailError.value = "";
  actionRow.value = null;
  action.value = "";
  reason.value = "";
  actionError.value = "";
}
function crisisUnauthorized() {
  logout();
  error.value = "登录已失效或无管理员权限，请重新登录";
}
function openAction(row, value) {
  actionRow.value = row;
  action.value = value;
  reason.value = "";
  actionError.value = "";
}
async function submitAction() {
  if (acting.value) return;
  const started = session;
  acting.value = true;
  try {
    await api("/actions", "POST", {
      type: current.value,
      id: actionRow.value.id,
      action: action.value,
      reason: reason.value.trim(),
    });
    if (started !== session) return;
    actionRow.value = null;
    await refresh();
  } catch (e) {
    if (started === session) actionError.value = e.message;
  } finally {
    if (started === session) acting.value = false;
  }
}
onMounted(() => {
  if (token.value) refresh();
});
defineExpose({ current, authenticated, refresh });
</script>
<style>
* {
  box-sizing: border-box;
}
body {
  margin: 0;
  font-family:
    Inter,
    -apple-system,
    BlinkMacSystemFont,
    "PingFang SC",
    sans-serif;
  color: #243a4b;
  background: #f3f7fa;
}
button,
input,
textarea {
  font: inherit;
}
button {
  cursor: pointer;
}
button:disabled {
  cursor: wait;
  opacity: 0.55;
}
.ops-app {
  display: flex;
  min-height: 100vh;
}
.sidebar {
  width: 226px;
  background: #203c52;
  color: #d7e9f5;
  position: fixed;
  inset: 0 auto 0 0;
  padding: 28px 16px;
  display: flex;
  flex-direction: column;
}
.side-brand {
  display: flex;
  align-items: center;
  gap: 12px;
  font-size: 19px;
  font-weight: 700;
  margin-bottom: 34px;
  padding: 0 8px;
}
.mark {
  display: grid;
  place-items: center;
  background: linear-gradient(135deg, #68c7ed, #54d0ad);
  color: #fff;
  width: 42px;
  height: 42px;
  border-radius: 14px;
  font-weight: 800;
  font-size: 25px;
}
.side-brand small {
  display: block;
  font-weight: 400;
  font-size: 11px;
  color: #9fbed0;
  margin-top: 3px;
}
.side-label {
  font-size: 10px;
  letter-spacing: 2px;
  padding: 0 14px;
  color: #7996ac;
}
.nav-item {
  display: flex;
  align-items: center;
  gap: 13px;
  text-align: left;
  border: 0;
  color: #b9d1df;
  background: transparent;
  border-radius: 10px;
  padding: 15px 16px;
  margin: 3px 0;
  font-size: 14px;
}
.nav-item > span:first-child {
  font-size: 20px;
  width: 22px;
}
.nav-item.active {
  background: linear-gradient(100deg, #4b9cd4, #477ea7);
  color: white;
  box-shadow: 0 5px 16px #162a3d55;
}
.nav-count {
  margin-left: auto;
  background: #e9a770;
  color: #fff;
  font-size: 11px;
  border-radius: 9px;
  padding: 0 5px;
}
.side-footer {
  margin-top: auto;
  padding: 20px 12px;
  color: #8facbd;
  font-size: 11px;
}
.side-footer button {
  display: block;
  border: 0;
  background: transparent;
  color: #bad0dc;
  font-size: 12px;
  margin-top: 16px;
  padding: 0;
}
.online-dot {
  display: inline-block;
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #70d7b6;
  margin-right: 6px;
}
.main {
  margin-left: 226px;
  padding: 36px 40px;
  width: calc(100% - 226px);
}
header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 28px;
}
h1 {
  font-size: 27px;
  margin: 7px 0 9px;
  letter-spacing: 1px;
}
h2 {
  font-size: 17px;
  margin: 0;
}
.overline {
  font-size: 10px;
  letter-spacing: 2px;
  color: #88a3af;
  margin: 0;
}
.muted {
  color: #8a9ca8;
  font-size: 12px;
}
.refresh {
  border: 1px solid #dce6eb;
  background: #fff;
  color: #708b98;
  padding: 11px 17px;
  border-radius: 9px;
  font-size: 12px;
}
.stats {
  display: grid;
  grid-template-columns: repeat(5, 1fr);
  gap: 16px;
  margin-bottom: 28px;
}
.stat-card {
  display: flex;
  gap: 14px;
  align-items: center;
  background: #fff;
  border: 1px solid #e2ebef;
  border-radius: 14px;
  padding: 22px 18px;
  box-shadow: 0 3px 14px #46677805;
}
.stat-icon {
  width: 42px;
  height: 42px;
  display: grid;
  place-items: center;
  border-radius: 12px;
  font-size: 24px;
}
.sky {
  background: #e5f5ff;
  color: #46a6cd;
}
.gold {
  background: #fff3d6;
  color: #dcac4d;
}
.coral {
  background: #ffe9e7;
  color: #dc8a83;
}
.mint {
  background: #e5f8ec;
  color: #54b184;
}
.stat-card span {
  font-size: 11px;
  color: #8699a7;
}
.stat-card strong {
  display: block;
  font-size: 27px;
  line-height: 1.3;
  margin-top: 5px;
}
.table-card {
  border-radius: 16px;
  background: #fff;
  border: 1px solid #e0e9ee;
  overflow: hidden;
}
.table-heading {
  padding: 25px;
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.table-heading p {
  font-size: 11px;
  color: #93a4ae;
  margin-bottom: 0;
}
.search {
  border: 1px solid #dde8ec;
  border-radius: 9px;
  padding: 10px 14px;
  font-size: 12px;
  width: 230px;
  background: #f8fbfc;
  outline: 0;
}
.table-scroll {
  overflow: auto;
}
table {
  width: 100%;
  border-collapse: collapse;
  font-size: 12px;
}
th {
  text-align: left;
  background: #f7fafc;
  color: #8498a7;
  font-weight: 500;
  padding: 14px 20px;
  border-block: 1px solid #edf1f3;
}
td {
  padding: 19px 20px;
  border-bottom: 1px solid #edf1f3;
}
td small {
  display: block;
  color: #9aabb5;
  font-size: 10px;
  margin-top: 4px;
}
.content-cell {
  max-width: 350px;
  white-space: pre-wrap;
  word-break: break-all;
  color: #718592;
}
.status-pill {
  display: inline-block;
  background: #e7f7ef;
  color: #54a681;
  padding: 4px 9px;
  border-radius: 6px;
  font-size: 10px;
  white-space: nowrap;
}
.status-pill.closed {
  background: #f3eded;
  color: #b88c86;
}
.actions {
  white-space: nowrap;
}
.actions button {
  border-radius: 5px;
  border: 1px solid transparent;
  padding: 5px 8px;
  font-size: 10px;
  margin-right: 5px;
}
.approve {
  background: #65b99c;
  color: white;
}
.reject {
  background: #fff0ef;
  color: #cc7f76;
  border-color: #f6d7d3 !important;
}
.detail {
  background: #f7fafd;
  color: #879aa8;
  border-color: #e0e8ee !important;
}
.table-footer {
  padding: 18px 25px;
  color: #9aabb5;
  font-size: 11px;
}
.empty {
  text-align: center;
  padding: 80px;
  color: #93a9b4;
}
.main > footer {
  padding: 32px;
  text-align: center;
  color: #a4b5be;
  font-size: 11px;
  letter-spacing: 2px;
}
.modal-mask {
  position: fixed;
  inset: 0;
  background: #17354966;
  display: flex;
  align-items: center;
  justify-content: center;
  z-index: 20;
  padding: 20px;
}
.dialog {
  background: white;
  width: 520px;
  max-height: 85vh;
  overflow: auto;
  border-radius: 18px;
  padding: 32px;
}
.dialog textarea {
  width: 100%;
  height: 130px;
  border: 1px solid #dce6eb;
  border-radius: 10px;
  padding: 15px;
  resize: vertical;
}
.dialog-actions {
  display: flex;
  gap: 14px;
  margin-top: 18px;
}
.dialog-actions > button {
  flex: 1;
}
.dialog dl {
  display: grid;
  grid-template-columns: 110px 1fr;
  gap: 12px;
  font-size: 12px;
  overflow-wrap: anywhere;
}
.dialog dt {
  color: #96a7af;
}
.dialog dd {
  margin: 0;
}
.primary-button {
  border: 0;
  border-radius: 9px;
  padding: 14px 20px;
  background: linear-gradient(100deg, #48b89b, #299e87);
  color: #fff;
  font-size: 13px;
}
.secondary-button {
  border: 1px solid #d4e4e2;
  border-radius: 9px;
  padding: 13px 20px;
  background: #f9fcfc;
  color: #688c88;
  font-size: 12px;
}
.login-shell {
  min-height: 100vh;
  background:
    radial-gradient(ellipse at 25% 20%, #d5eee7, transparent 60%), #eef5fa;
  display: grid;
  place-items: center;
}
.login-card {
  width: 420px;
  max-width: 95vw;
  padding: 42px;
  background: #ffffffed;
  border: 1px solid #e1e9ec;
  border-radius: 24px;
  box-shadow: 0 20px 70px #60868216;
}
.login-card > .mark {
  margin-bottom: 24px;
}
.login-card label {
  display: block;
  font-size: 12px;
  color: #7a929f;
  margin: 30px 0 10px;
}
.login-card input {
  width: 100%;
  border: 1px solid #dbe5e9;
  border-radius: 9px;
  padding: 14px;
  font-size: 12px;
}
.login-card > button {
  display: block;
  width: 100%;
  margin-top: 16px;
}
.login-card small {
  display: block;
  color: #a2b1b8;
  font-size: 10px;
  margin-top: 28px;
  text-align: center;
}
.error,
.error-banner {
  color: #bc6f64;
  font-size: 12px;
}
.error-banner {
  background: #fff1ed;
  padding: 14px;
  border-radius: 10px;
  margin-bottom: 20px;
}
@media (max-width: 1100px) {
  .stats {
    grid-template-columns: repeat(3, 1fr);
  }
  .main {
    padding: 28px 22px;
  }
  .sidebar {
    width: 190px;
  }
  .main {
    margin-left: 190px;
    width: calc(100% - 190px);
  }
}
@media (max-width: 700px) {
  .sidebar {
    width: 65px;
    padding: 18px 4px;
  }
  .side-brand > div,
  .side-label,
  .side-footer,
  .nav-item {
    font-size: 0;
  }
  .side-brand {
    padding: 0;
  }
  .nav-item {
    padding: 12px;
  }
  .nav-item > span:first-child {
    font-size: 23px;
  }
  .main {
    margin-left: 65px;
    width: calc(100% - 65px);
    padding: 22px 14px;
  }
  .stats {
    grid-template-columns: repeat(2, 1fr);
  }
  .table-heading {
    display: block;
  }
  .search {
    margin-top: 16px;
    width: 100%;
  }
  .refresh {
    display: none;
  }
  h1 {
    font-size: 21px;
  }
}
.case-context {
  font-size: 12px;
  border-top: 1px solid #e3eceb;
  margin-top: 20px;
  padding-top: 14px;
}
.context-message {
  padding: 10px 12px;
  background: #f4f9f8;
  border-radius: 8px;
  margin: 8px 0;
}
.context-message small {
  color: #80959f;
}
.context-message p {
  margin: 5px 0;
  white-space: pre-wrap;
}
</style>
