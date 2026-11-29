<template>
  <div id="admin-app">
    <!-- 顶部导航与角色切换区 -->
    <div class="header-bar">
      <div class="logo">OUC同频 · 管理后台</div>

      <!-- 菜单区：根据角色动态显示 -->
      <div class="nav-menu">
        <div class="nav-item active">📊 数据看板</div>
        <!-- 只有 admin 和 auditor 能看到审核台 -->
        <div v-if="currentRole !== 'viewer'" class="nav-item">🛡️ 审核台</div>
        <!-- 只有 admin 能看到热力图 -->
        <div v-if="currentRole === 'admin'" class="nav-item">🔥 情绪热力图</div>
      </div>

      <!-- 模拟角色切换器 -->
      <div class="role-switcher">
        当前身份：
        <el-select v-model="currentRole" style="width: 120px">
          <el-option label="超级管理员" value="admin" />
          <el-option label="内容审核员" value="auditor" />
          <el-option label="只读访客" value="viewer" />
        </el-select>
      </div>
    </div>

    <!-- 内容区 -->
    <div class="main-content">
      <DataBoard />
    </div>
  </div>
</template>

<script setup>
import { ref } from 'vue'
import DataBoard from './views/DataBoard.vue'

// 核心权限控制变量：默认是管理员
const currentRole = ref('admin')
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
