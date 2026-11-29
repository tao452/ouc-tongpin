<template>
  <div id="admin-app">
    <!-- 顶部导航与角色切换区 -->
    <div class="header-bar">
      <div class="logo">OUC同频 · 管理后台</div>

      <!-- 菜单区：根据演示角色动态显示 -->
      <div class="nav-menu">
        <div
          class="nav-item"
          :class="{ active: currentView === 'dashboard' }"
          @click="currentView = 'dashboard'"
        >📊 数据看板</div>
        <!-- 只有 admin 和 auditor 能看到审核台 -->
        <div
          v-if="currentRole !== 'viewer'"
          class="nav-item"
          :class="{ active: currentView === 'audit' }"
          @click="currentView = 'audit'"
        >🛡️ 审核台</div>
        <!-- 只有 admin 能看到热力图 -->
        <div
          v-if="currentRole === 'admin'"
          class="nav-item"
          :class="{ active: currentView === 'heatmap' }"
          @click="currentView = 'heatmap'"
        >🔥 情绪热力图</div>
      </div>

      <!-- 演示角色切换器：仅用于展示菜单差异，不是真实鉴权 -->
      <div class="role-switcher">
        <span>演示身份（非真实鉴权）：</span>
        <el-select v-model="currentRole" style="width: 120px">
          <el-option label="超级管理员" value="admin" />
          <el-option label="内容审核员" value="auditor" />
          <el-option label="只读访客" value="viewer" />
        </el-select>
      </div>
    </div>

    <!-- 内容区：按当前菜单切换；角色降级时自动回到有权访问的看板 -->
    <div class="main-content">
      <Audit v-if="currentView === 'audit'" />
      <Heatmap v-else-if="currentView === 'heatmap'" />
      <DataBoard v-else />
    </div>
  </div>
</template>

<script setup>
import { ref, watch } from 'vue'
import DataBoard from './views/DataBoard.vue'
import Audit from './views/Audit.vue'
import Heatmap from './views/Heatmap.vue'

// 演示用角色切换器：数据来自前端下拉框，不代表服务端身份。
// 真实 RBAC 须由后端按 JWT 中的角色下发菜单，并在接口侧做鉴权（US-27 后续迭代）。
const currentRole = ref('admin')
const currentView = ref('dashboard')

// 角色降级后若当前页面已无权限，退回看板，避免越权停留。
watch(currentRole, () => {
  if (currentRole.value === 'viewer' && currentView.value !== 'dashboard') {
    currentView.value = 'dashboard'
  } else if (currentRole.value === 'auditor' && currentView.value === 'heatmap') {
    currentView.value = 'dashboard'
  }
})

defineExpose({ currentRole, currentView })
</script>

<style>
#admin-app {
  min-height: 100vh;
  background: #f5f7fa;
  padding: 16px;
  box-sizing: border-box;
}

/* 顶部导航栏样式 */
.header-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  background: #fff;
  padding: 0 20px;
  height: 60px;
  border-radius: 8px;
  box-shadow: 0 2px 12px 0 rgba(0, 0, 0, 0.05);
  margin-bottom: 16px;
}

.logo {
  font-size: 18px;
  font-weight: bold;
  color: #303133;
}

.nav-menu {
  display: flex;
  gap: 20px;
}

.nav-item {
  cursor: pointer;
  font-size: 15px;
  color: #606266;
  padding: 10px 0;
  border-bottom: 2px solid transparent;
}

.nav-item.active {
  color: #409EFF;
  border-bottom: 2px solid #409EFF;
  font-weight: bold;
}

.role-switcher {
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 14px;
  color: #606266;
}
</style>
