<template>
  <div class="audit-page">
    <el-card shadow="never" class="audit-card">
      <template #header>
        <div class="card-header">
          <span class="card-title">待审核内容</span>
          <div class="header-actions">
            <el-button type="success" :disabled="!selected.length" @click="handleBatch('approve')">
              批量通过
            </el-button>
            <el-button type="danger" :disabled="!selected.length" @click="handleBatch('reject')">
              批量驳回
            </el-button>
          </div>
        </div>
      </template>

      <el-table
        :data="tableData"
        border
        stripe
        @selection-change="handleSelectionChange"
      >
        <el-table-column type="selection" width="50" align="center" />
        <el-table-column prop="id" label="ID" width="80" align="center" />
        <el-table-column prop="user" label="用户" width="140" />
        <el-table-column prop="content" label="内容" min-width="260" show-overflow-tooltip />
        <el-table-column prop="time" label="时间" width="170" />
      </el-table>

      <el-pagination
        class="pagination"
        background
        layout="total, prev, pager, next"
        :total="tableData.length"
        :page-size="10"
      />
    </el-card>
  </div>
</template>

<script setup>
import { ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'

// 演示数据（审核对象已换成搭子场景：需求 / 申请 / 状态 / 举报；真实接库待 #31）
const tableData = ref([
  { id: 1001, user: 'M3', content: '[需求] 今晚七点操场找人打球，缺一个', time: '2026-11-30 09:12:33' },
  { id: 1002, user: 'M5', content: '[申请] 想加入你的自习搭，可以吗？', time: '2026-11-30 09:45:10' },
  { id: 1003, user: 'M2', content: '[状态] 求饭搭 · 南门食堂，六点', time: '2026-11-30 10:03:51' },
  { id: 1004, user: 'M6', content: '[举报] 该需求重复发布且联系方式可疑', time: '2026-11-30 10:22:08' },
  { id: 1005, user: 'M4', content: '[需求] 周末图书馆备考，找一个学习搭', time: '2026-11-30 11:05:44' },
  { id: 1006, user: 'M1', content: '[纠纷] 双方对是否到场存在争议，请处置', time: '2026-11-30 11:30:19' }
])

const selected = ref([])

// 勾选变化时记录选中的行
const handleSelectionChange = (rows) => {
  selected.value = rows
}

// 批量处理（mock）
const handleBatch = (type) => {
  const ids = selected.value.map((item) => item.id)

  // 驳回前弹确认框，防止误操作
  if (type === 'reject') {
    ElMessageBox.confirm(
      `确定要驳回选中的 ${ids.length} 条内容吗？`,
      '批量驳回',
      { confirmButtonText: '确定', cancelButtonText: '取消', type: 'warning' }
    ).then(() => {
      ElMessage.warning(`已驳回 ${ids.length} 条内容（ID: ${ids.join('、')}）`)
      removeRows(ids)
    }).catch(() => {})
  } else {
    ElMessage.success(`已通过 ${ids.length} 条内容（ID: ${ids.join('、')}）`)
    removeRows(ids)
  }
}

// mock：从列表移除已处理的行
const removeRows = (ids) => {
  tableData.value = tableData.value.filter((item) => !ids.includes(item.id))
}
</script>

<style scoped>
.audit-page {
  padding: 4px;
}

.card-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
}

.card-title {
  font-size: 16px;
  font-weight: 600;
}

.pagination {
  margin-top: 16px;
  justify-content: flex-end;
}
</style>