<template>
  <div class="data-board">
    <!-- 顶部统计卡片：真实查库字段（GET /api/admin/stats），无数据时为 0 -->
    <el-row :gutter="20" class="stat-row">
      <el-col v-for="item in stats" :key="item.title" :xs="24" :sm="12" :lg="8">
        <el-card class="stat-card" shadow="hover">
          <div class="stat-body">
            <div class="stat-icon" :style="{ background: item.bg }">
              <el-icon :size="26" color="#fff">
                <component :is="item.icon" />
              </el-icon>
            </div>
            <div class="stat-info">
              <div class="stat-title">{{ item.title }}</div>
              <div class="stat-value">{{ item.value.toLocaleString() }}</div>
              <div class="stat-sub">{{ item.sub }}</div>
            </div>
          </div>
        </el-card>
      </el-col>
    </el-row>

    <!-- 真实统计概览：直接由上方字段绘制，不引入任何写死数字 -->
    <el-row :gutter="20" class="chart-row">
      <el-col :xs="24">
        <el-card class="chart-card" shadow="never">
          <template #header>
            <span class="chart-title">搭子运营概览（真实查库）</span>
          </template>
          <div ref="overviewRef" class="chart-container"></div>
        </el-card>
      </el-col>
    </el-row>

    <div class="source-note">
      指标来自 GET /api/admin/stats 真实查库；前端接接口待 #38 完成，当前展示初始空库值 0（不再是写死的 1286/3421）。
    </div>
  </div>
</template>

<script setup>
import { ref, shallowRef, onMounted, onBeforeUnmount } from 'vue'
import * as echarts from 'echarts'
import { User, Position, ChatDotRound, Check, Connection } from '@element-plus/icons-vue'

/* ---------------- 统计卡片：字段与契约 AdminStats 一一对应 ----------------
   初值为 0（空库真实值）。接口接入后由 GET /api/admin/stats 覆盖。 */
const stats = shallowRef([
  { key: 'demandTotal', title: '发布需求总数', value: 0, sub: 'buddy_demand', icon: ChatDotRound, bg: 'linear-gradient(135deg, #4facfe 0%, #00f2fe 100%)' },
  { key: 'openDemandTotal', title: '开放中需求', value: 0, sub: 'status=OPEN', icon: Position, bg: 'linear-gradient(135deg, #43e97b 0%, #38f9d7 100%)' },
  { key: 'userTotal', title: '注册用户数', value: 0, sub: 'users', icon: User, bg: 'linear-gradient(135deg, #fa709a 0%, #fee140 100%)' },
  { key: 'verifiedUserTotal', title: '已认证用户', value: 0, sub: 'auth.student_no', icon: Check, bg: 'linear-gradient(135deg, #30cfd0 0%, #330867 100%)' },
  { key: 'teamTotal', title: '组队空间数', value: 0, sub: 'team', icon: Connection, bg: 'linear-gradient(135deg, #a18cd1 0%, #fbc2eb 100%)' }
])

const overviewOption = () => ({
  tooltip: { trigger: 'axis' },
  grid: { left: 90, right: 30, top: 30, bottom: 30 },
  xAxis: { type: 'value', name: '数量' },
  yAxis: {
    type: 'category',
    data: stats.value.map(item => item.title)
  },
  series: [{
    name: '数量',
    type: 'bar',
    data: stats.value.map(item => item.value),
    itemStyle: { color: '#426B7A', borderRadius: [0, 4, 4, 0] }
  }]
})

/* ---------------- ECharts 初始化 / 销毁 ---------------- */
const overviewRef = ref(null)
let overviewChart = null

const handleResize = () => overviewChart?.resize()

onMounted(() => {
  overviewChart = echarts.init(overviewRef.value)
  overviewChart.setOption(overviewOption())
  window.addEventListener('resize', handleResize)
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', handleResize)
  overviewChart?.dispose()
})
</script>

<style scoped>
.data-board { padding: 4px; }
.stat-row { margin-bottom: 20px; }
.stat-card { margin-bottom: 16px; border-radius: 10px; }
.stat-card :deep(.el-card__body) { padding: 20px; }
.stat-body { display: flex; align-items: center; gap: 16px; }
.stat-icon {
  width: 56px; height: 56px; border-radius: 12px; display: flex;
  align-items: center; justify-content: center; flex-shrink: 0;
}
.stat-title { font-size: 13px; color: #909399; }
.stat-value { font-size: 26px; font-weight: 700; color: #303133; line-height: 1.3; }
.stat-sub { font-size: 12px; color: #67c23a; }
.chart-card { border-radius: 10px; }
.chart-card :deep(.el-card__header) { font-weight: 600; }
.chart-container { height: 300px; width: 100%; }
.source-note { margin-top: 16px; font-size: 12px; color: #909399; }
</style>
